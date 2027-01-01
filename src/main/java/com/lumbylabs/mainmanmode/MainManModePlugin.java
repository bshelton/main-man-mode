package com.lumbylabs.mainmanmode;

import com.google.inject.Provides;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.GrandExchangeOfferChanged;
import net.runelite.api.Player;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.ImageUtil;
import net.runelite.http.api.loottracker.LootRecordType;

/** RuneLite entry point. Event handlers collect game observations and pass them to the active session. */
@PluginDescriptor(name = Rebuild.MODE, internalName = MainManModeConfig.GROUP,
	description = "Start fresh on your existing main. Earn gear through drops and loot profits without clearing your bank.",
	tags = {"main", "rebuild", "gear", "progress", "loot", "challenge"})
public class MainManModePlugin extends Plugin
{
	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private ConfigManager configs;
	@Inject private MainManModeConfig config;
	@Inject private ItemManager items;
	@Inject private ClientToolbar toolbar;
	@Inject private OverlayManager overlays;
	@Inject private ScheduledExecutorService executor;

	private NavigationButton button;
	private volatile Session active;
	// Chained on the client thread. Pending writes finish before any subsequent login reads.
	private CompletableFuture<Void> io = CompletableFuture.completedFuture(null);

	/** Supply the same RuneLite configuration to the plugin and its overlays. */
	@Provides
	MainManModeConfig provideConfig(ConfigManager manager)
	{
		return manager.getConfig(MainManModeConfig.class);
	}

	/** Register the sidebar and overlays, then request the current profile on the client thread. */
	@Override
	protected void startUp()
	{
		Session session = new Session();
		active = session;
		button = NavigationButton.builder().tooltip("Main Man Mode").icon(ImageUtil.loadImageResource(MainManModePlugin.class, "icon.png"))
			.panel(session.panel).build();
		toolbar.addNavigation(button);
		overlays.add(session.overlay);
		overlays.add(session.gearOverlay);
		overlays.add(session.unlocks);
		session.display(null, "Log in to start");
		reload();
	}

	/** Invalidate outstanding session callbacks before removing overlays and closing the dashboard. */
	@Override
	protected void shutDown()
	{
		Session session = active;
		active = null;
		toolbar.removeNavigation(button);
		overlays.remove(session.overlay);
		overlays.remove(session.gearOverlay);
		overlays.remove(session.unlocks);
		session.dashboard.dispose();
		SwingUtilities.invokeLater(() -> session.panel.syncWarning(null));
	}

	/**
	 * Discard temporary reward evidence on transitions. Wait through scene loading before checking the
	 * profile.
	 */
	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		Session session = active;
		if (session != null && session.loot != null && event.getGameState() != GameState.LOGGED_IN)
		{
			session.loot.raid = null;
			session.loot.possessions.lunar.reset();
			if (event.getGameState() != GameState.LOADING)
			{
				session.loot.fees.reset();
			}
		}
		if (event.getGameState() != GameState.LOADING)
		{
			reload();
		}
	}

	/** Process death fees and kill counts from game messages. Save only when a rule accepts the message. */
	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		Session session = active;
		if (session == null || !session.ready()
			|| (event.getType() != ChatMessageType.GAMEMESSAGE && event.getType() != ChatMessageType.SPAM))
		{
			return;
		}
		if (event.getType() == ChatMessageType.GAMEMESSAGE && session.state.wallet())
		{
			long fee = session.loot.fees.message(event.getMessage(), client.getTickCount(), session.containers::reclaimVisible);
			if (session.loot.possessions.profit.reclaim(session.state, fee))
			{
				session.publish(true);
				return;
			}
		}
		if (session.state.grinds.message(session.state, event.getMessage()))
		{
			session.publish(true);
		}
	}

	/** Hide gear markers on Gauntlet entry and flag rune pouch changes for the next supply check. */
	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		Session session = active;
		if (session != null && session.containers != null && event.getVarbitId() == VarbitID.PLAYER_IN_GAUNTLET)
		{
			session.inGauntlet();
		}
		if (session != null && session.containers != null && session.state.wallet()
			&& SupplyTracker.pouchChanged(event.getVarbitId()))
		{
			session.containers.supplies.changed(false);
		}
	}

	/** Tell the supply tracker about local deaths so lost items do not look like ordinary consumption. */
	@Subscribe
	public void onActorDeath(ActorDeath event)
	{
		Session session = active;
		if (session != null && session.containers != null && event.getActor() == client.getLocalPlayer())
		{
			session.containers.supplies.death();
		}
	}

	/** Mark a closed Lunar Chest for settlement when the final container update may be missing. */
	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		Session session = active;
		if (event.getGroupId() == InterfaceID.PMOON_REWARD && session != null && session.loot != null)
		{
			if (config.autoPickups() || (session.state != null && session.state.dropOnly()))
			{
				session.loot.possessions.lunar.screenClosed();
			}
		}
	}

	/** Retry login until ready, settle delayed rewards and expenses, then account for active grind time. */
	@Subscribe
	public void onGameTick(GameTick event)
	{
		Session session = active;
		if (session == null)
		{
			return;
		}
		if (session.overlay.view == null || !session.ready())
		{
			session.load();
			return;
		}
		session.checkGauntlet();
		Possessions held = session.loot.possessions;
		if (held.lunar.settleClosed(session.state, held.profit, client.getTickCount()))
		{
			session.publish(true);
		}
		if (session.state.wallet())
		{
			boolean fee = session.loot.possessions.profit.reclaim(session.state, session.loot.fees.poll(client.getTickCount()));
			boolean supplies = !session.insideGauntlet && session.containers.supplies.flush(session.loot.possessions, session.state);
			if (fee || supplies)
			{
				session.publish(true);
			}
		}
		if (session.offers.tick(session.state, client.getTickCount()))
		{
			session.publish(true);
		}
		if (session.state.grind != 0 && ++session.activeTicks >= 50)
		{
			session.flushTicks();
			session.publish(true);
		}
		else if (session.activeTicks > 0 && session.activeTicks % 10 == 0)
		{
			session.overlay.updateRate(session.overlay.view, session.activeTicks);
		}
		if (session.dirty)
		{
			session.publish(false);
		}
	}

	/** Publish a wallet update when a live order changes the journal. */
	@Subscribe
	public void onGrandExchangeOfferChanged(GrandExchangeOfferChanged event)
	{
		Session session = active;
		if (session != null && session.ready() && session.offers.changed(session.state, event.getSlot(), event.getOffer()))
		{
			session.publish(true);
		}
	}

	/** Route reward chests to their claim handlers and regular containers to pickup and ownership tracking. */
	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		Session session = active;
		if (session != null && session.ready() && session.state.run > 0 && !session.inGauntlet())
		{
			int before = session.state.history.size();
			if (event.getContainerId() == InventoryID.PMOON_REWARDINV)
			{
				Possessions held = session.loot.possessions;
				if (config.autoPickups() || session.state.dropOnly())
				{
					held.lunar.changed(session.state, held.profit, client.getTickCount(), event.getItemContainer()::count);
				}
				if (session.state.history.size() != before)
				{
					session.publish(true);
				}
				return;
			}
			RaidRewards raid = session.loot.raid;
			if (raid != null && raid.watching(event.getContainerId()))
			{
				session.flushTicks();
				if (raid.changed(session.loot, session.state, client.getTickCount(), System.currentTimeMillis(),
					event.getItemContainer()::count, config.autoPickups()))
				{
					session.publish(true);
				}
				return;
			}
			session.dirty |= session.containers.update(event.getContainerId(), event.getItemContainer(),
				session.loot.possessions, session.state);
			int coins = session.loot.possessions.claimCoins();
			if (coins > 0 && config.autoPickups())
			{
				session.loot.receive(session.state, client.getTickCount(), System.currentTimeMillis(),
					"Pickpocket coin pouches", List.of(new LootSession.Stack(ItemID.COINS, ItemID.COINS, coins, 1, false)),
					RewardSource.CLAIMED, true);
			}
			if (session.state.history.size() != before)
			{
				session.publish(true);
			}
		}
	}

	/** Recheck the account before accepting further edits for the previous character. */
	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		reload();
	}

	/** Queue a client-thread login check that expires if the plugin restarts. */
	private void reload()
	{
		Session session = active;
		clientThread.invokeLater(() ->
		{
			if (session != null && session == active)
			{
				session.load();
			}
		});
	}

	/** Capture Collection Log search results only while the player is reviewing a new run. */
	@Subscribe
	public void onScriptPreFired(ScriptPreFired event)
	{
		Session session = active;
		if (session != null && event.getScriptId() == SnapshotReader.LOG_SEARCH_ITEM
			&& session.dashboard.draft != null && session.ready())
		{
			session.snapshots.observe(event, session.dashboard.draft);
		}
	}

	/** Return the canonical item ID for a menu entry, or -1 for invalid items and bank placeholders. */
	private int menuItem(MenuEntry entry)
	{
		int raw = ItemMenu.rawId(entry);
		if (raw <= 0 || raw >= client.getItemCount() || items.getItemComposition(raw).getPlaceholderTemplateId() != -1)
		{
			return -1;
		}
		return Gear.canonicalize(items, raw);
	}

	/** Add rebuild actions for eligible items using the active run's permissions. */
	@Subscribe
	public void onMenuOpened(MenuOpened event)
	{
		Session session = active;
		if (session == null || !session.ready() || session.state.run == 0 || session.inGauntlet())
		{
			return;
		}
		View view = session.overlay.view;
		if (view == null || view.run != session.state.run)
		{
			return;
		}
		MenuEntry[] entries = event.getMenuEntries();
		for (int index = entries.length - 1; index >= 0; index--)
		{
			MenuEntry entry = entries[index];
			if (!ItemMenu.supported(entry.getType(), entry.getParam1()))
			{
				continue;
			}
			int id = menuItem(entry);
			if (id <= 0)
			{
				continue;
			}
			String name = items.getItemComposition(id).getMembersName();
			Menu menu = client.getMenu().createMenuEntry(1).setOption("Main Man Mode")
				.setTarget(name).setType(MenuAction.RUNELITE).createSubMenu();
			for (ItemAction action : ItemAction.options(view, id))
			{
				menu.createMenuEntry(0).setOption(action.label).setType(MenuAction.RUNELITE)
					.onClick(ignored -> view.edit.accept(state -> action.applyFromMenu(state, id, name,
						message -> client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, null))));
			}
			return;
		}
	}

	/** Record pickup and reward evidence, enforce configured gear rules and reserve GP for funded buys. */
	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		Session session = active;
		if (event.isConsumed() || session == null || session.inGauntlet())
		{
			return;
		}
		MenuAction action = event.getMenuAction();
		if ((action == MenuAction.GAME_OBJECT_FIRST_OPTION || action == MenuAction.GAME_OBJECT_SECOND_OPTION)
			&& session.ready() && session.state.run > 0 && client.getVarbitValue(VarbitID.GAUNTLET_REWARD_AVAILABLE) != 0)
		{
			session.loot.gauntlet.click(event.getId(), client.getTickCount());
		}
		if (session.loot != null && (action == MenuAction.CC_OP || action == MenuAction.CC_OP_LOW_PRIORITY)
			&& (event.getParam1() == InterfaceID.DeathOffice.TAKEALL
			|| event.getParam1() == InterfaceID.DeathOffice.ITEMS || event.getParam1() == InterfaceID.GravestoneGeneric.PAYBUTTON
			|| event.getParam1() == InterfaceID.GravestoneRetrieval.BUTTON || event.getParam1() == InterfaceID.GravestoneRetrieval.BUTTON_BANK))
		{
			session.loot.fees.clicked(client.getTickCount());
		}
		if (session.loot != null)
		{
			session.loot.possessions.lunar.click(event.getParam1(), event.getMenuOption(),
				event.getMenuEntry().getItemId(), client.getTickCount());
		}
		if (session.loot != null && session.loot.raid != null)
		{
			session.loot.raid.click(event.getParam1(), event.getMenuOption(),
				event.getMenuEntry().getItemId(), client.getTickCount());
		}
		if (event.getParam1() == InterfaceID.Inventory.ITEMS
			&& (action == MenuAction.CC_OP || action == MenuAction.CC_OP_LOW_PRIORITY)
			&& session.ready() && session.state.wallet())
		{
			String option = event.getMenuOption();
			if ("Open-all".equalsIgnoreCase(option) || "Open".equalsIgnoreCase(option))
			{
				session.loot.possessions.pouches.open(ItemMenu.rawId(event.getMenuEntry()), client.getTickCount());
			}
			boolean drink = "Drink".equalsIgnoreCase(option);
			if (drink || "Eat".equalsIgnoreCase(option))
			{
				session.containers.supplies.consume(session.loot.possessions.profit, ItemMenu.rawId(event.getMenuEntry()), drink);
			}
			else if ("Drop".equalsIgnoreCase(option))
			{
				session.containers.supplies.dropping();
			}
		}
		if ("Take".equalsIgnoreCase(event.getMenuOption()) && (action == MenuAction.GROUND_ITEM_FIRST_OPTION
			|| action == MenuAction.GROUND_ITEM_SECOND_OPTION || action == MenuAction.GROUND_ITEM_THIRD_OPTION
			|| action == MenuAction.GROUND_ITEM_FOURTH_OPTION || action == MenuAction.GROUND_ITEM_FIFTH_OPTION))
		{
			if (session.ready() && session.state.run > 0)
			{
				int raw = event.getId();
				session.loot.possessions.take(raw, Gear.canonicalize(items, raw), client.getTickCount(), config.autoPickups(),
					session.containers.sackCount(raw));
			}
			return;
		}
		if (config.blockLocked() && ItemMenu.equip(action, event.getParam1(), event.getMenuOption())
			&& session.ready() && session.state.run > 0)
		{
			int id = menuItem(event.getMenuEntry());
			if (ItemMenu.block(event, session.state, id, id > 0 && Gear.matches(items, id)))
			{
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Main Man Mode: "
					+ items.getItemComposition(id).getMembersName() + " is locked. Equip blocked.", null);
			}
			return;
		}
		if (!GeRestriction.isConfirmation(action, event.getParam1()))
		{
			return;
		}
		GeRestriction restriction = config.geRestriction();
		if (!session.ready() || session.state.run == 0 || (restriction == GeRestriction.OFF && session.state.wallet()))
		{
			return;
		}
		int type = client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE);
		int raw = client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH);
		if (type != 0 || raw <= 0 || raw >= client.getItemCount())
		{
			return;
		}
		int id = Gear.canonicalize(items, raw);
		boolean gear = Gear.matches(items, id);
		if (!restriction.blocks(session.state, type, id, gear))
		{
			return;
		}
		String name = items.getItemComposition(id).getMembersName();
		String reason = name + " is locked in run " + session.state.run + ".";
		if (session.state.dropOnly())
		{
			reason = "Obtain " + name + " before buying it on the GE.";
		}
		else if (gear && session.state.wallet())
		{
			int slot = client.getVarbitValue(VarbitID.GE_SELECTEDSLOT) - 1;
			int quantity = client.getVarbitValue(VarbitID.GE_NEWOFFER_QUANTITY);
			long price = client.getVarpLongValue(VarPlayerID.GE_NEWOFFER_PRICE);
			if (session.offers.reserve(session.state, slot, raw, id, quantity, price, client.getTickCount()))
			{
				session.publish(true);
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
					String.format("Main Man Mode: Reserved %,d eligible GP for %s. Unlocks on purchase.", quantity * price, name), null);
				return;
			}
			if (quantity > 0 && price > 0 && price <= Long.MAX_VALUE / quantity && price * quantity > session.state.availableGp())
			{
				reason = String.format("%s needs %,d GP. You have %,d eligible GP available.",
					name, price * quantity, session.state.availableGp());
			}
			else
			{
				reason = "Cannot verify a new offer. Wait for GE updates and use an empty slot.";
			}
		}
		event.consume();
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Main Man Mode: " + reason + " Buy offer blocked.", null);
	}

	/**
	 * Turn Loot Tracker stacks into priced observations. Later inventory or chest evidence determines
	 * credit.
	 */
	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		Session session = active;
		if (session == null || !session.ready() || session.state.run == 0 || session.inGauntlet())
		{
			return;
		}
		RewardSource type = RewardSource.from(event.getType(), event.getName());
		RaidRewards.Raid raid = event.getType() == LootRecordType.EVENT ? RaidRewards.Raid.source(event.getName()) : null;
		if (type == null && raid == null)
		{
			return;
		}
		List<LootSession.Stack> stacks = new ArrayList<>();
		for (ItemStack stack : event.getItems())
		{
			int raw = stack.getId();
			if (raw > 0 && stack.getQuantity() > 0 && items.getItemComposition(raw).getPlaceholderTemplateId() == -1)
			{
				int id = Gear.canonicalize(items, raw);
				stacks.add(new LootSession.Stack(raw, id, stack.getQuantity(), items.getItemPrice(id),
					Gear.matches(items, id)));
			}
		}
		if (raid != null)
		{
			if (session.loot.raid == null)
			{
				session.loot.raid = new RaidRewards();
			}
			session.loot.raid.preview(raid, stacks);
			return;
		}
		int before = session.state.history.size();
		if (type == RewardSource.DIRECT || (type == RewardSource.PICKPOCKET && !session.state.goals.isEmpty()
			&& stacks.stream().anyMatch(stack -> session.state.goals.contains(stack.getId()))))
		{
			session.flushTicks();
		}
		if (session.loot.receive(session.state, client.getTickCount(), System.currentTimeMillis(), event.getName(), stacks, type,
			type != RewardSource.NPC && config.autoPickups()))
		{
			session.publish(before != session.state.history.size());
		}
	}

	/**
	 * Lives from plugin startup to shutdown and can serve several accounts in sequence.
	 * Changing generation invalidates callbacks that still belong to a previous profile load.
	 */
	private final class Session
	{
		final UnlockOverlay unlocks = new UnlockOverlay(MainManModePlugin.this, config);
		final OfferTracker offers = new OfferTracker(client::getGrandExchangeOffers,
			raw -> raw > 0 && raw < client.getItemCount() ? Gear.canonicalize(items, raw) : -1, this::flushTicks);
		final GearOverlay gearOverlay = new GearOverlay(config);
		ContainerTracker containers;
		private boolean insideGauntlet;
		boolean dirty;
		final ProgressOverlay overlay = new ProgressOverlay(MainManModePlugin.this, config);
		final SnapshotReader snapshots = new SnapshotReader(client, items);
		final Dashboard dashboard = new Dashboard(configs, v -> scanRewards(v, false), v -> scanRewards(v, true),
			(ids, callback) -> clientThread.invokeLater(() ->
			{
				if (ready())
				{
					Map<Integer, Long> prices = new HashMap<>();
					ids.forEach(id -> prices.put(id, items.getItemPrice(id)));
					SwingUtilities.invokeLater(() -> callback.accept(prices));
				}
			}));
		final RebuildPanel panel = new RebuildPanel(dashboard::open,
			() -> configs.setConfiguration(MainManModeConfig.GROUP, "overlay", !config.overlay()));
		final ItemDisplayCache itemCache = new ItemDisplayCache(items);
		String profile;
		ProfileStore.PendingSave pendingSave;
		ProfileSync sync;
		LoginCheck lastStatus;
		Rebuild state;
		LootSession loot;
		volatile int generation;

		/** Read the local name on the client thread. The player can still be absent during login. */
		private String playerName()
		{
			Player player = client.getLocalPlayer();
			return player == null ? null : player.getName();
		}

		/** Require a loaded journal for the current account and a named, logged-in player before editing. */
		boolean ready()
		{
			return active == this && state != null && profile.equals(configs.getRSProfileKey())
				&& client.getGameState() == GameState.LOGGED_IN && !java.util.Objects.toString(playerName(), "").isBlank();
		}

		/** Update overlays immediately and queue the same snapshot for Swing, skipping superseded views. */
		void display(View view, String message)
		{
			if (view == null || overlay.view == null || overlay.view.run != view.run)
			{
				unlocks.clear();
			}
			else if (config.unlockNotifications() && overlay.view.history.size() != view.history.size())
			{
				unlocks.update(overlay.view, view, items::getImage);
			}
			overlay.updateRate(view, activeTicks);
			overlay.view = view;
			gearOverlay.view = view;
			SwingUtilities.invokeLater(() ->
			{
				if (active == this && (view == null || overlay.view == view))
				{
					panel.update(view, message);
					dashboard.receive(view, message);
				}
			});
		}

		/**
		 * Decide whether to wait, reuse a loaded profile or queue a disk read behind earlier writes. A
		 * conflict pauses tracking until the player chooses a save.
		 */
		void load()
		{
			String key = configs.getRSProfileKey();
			LoginCheck check = LoginCheck.next(client.getGameState(), key, playerName(), profile,
				state != null, overlay.view != null);
			if (check == LoginCheck.WAITING || check == LoginCheck.SIGNED_OUT)
			{
				if (profile != null || lastStatus != check)
				{
					if (state != null && activeTicks > 0)
					{
						flushTicks();
						save();
					}
					generation++;
					showSyncWarning(generation, null);
					profile = null;
					releaseProfile();
					display(null, check == LoginCheck.WAITING ? "Waiting for player profile…" : "Log in to start");
				}
				lastStatus = check;
				return;
			}
			if (check == LoginCheck.PUBLISH)
			{
				if (state.run > 0)
				{
					baseline();
				}
				publish(false);
			}
			if (check != LoginCheck.LOAD)
			{
				return;
			}
			lastStatus = check;
			int token = ++generation;
			showSyncWarning(token, null);
			profile = key;
			pendingSave = new ProfileStore.PendingSave();
			ProfileSync channel = new ProfileSync(configs, key);
			sync = channel;
			releaseProfile();
			display(null, "Loading profile…");
			io = io.handleAsync((unused, error) ->
			{
				try
				{
					var dir = getPluginDirectory();
					Rebuild local = ProfileStore.load(dir, key);
					Rebuild loaded = channel.load(dir, local);
					if (channel.conflict != null)
					{
						List<String> copies = channel.conflict.summaries();
						List<Integer> grinds = channel.conflict.choices.stream().map(c -> c.grind).collect(Collectors.toList());
						clientThread.invokeLater(() -> compare(token, key, channel, copies, grinds));
						return null;
					}
					channel.publish(dir, loaded.history);
					showSyncWarning(token, channel.warning);
					if (loaded.history.isEmpty() && channel.warning != null)
					{
						fail(token, "Sync paused");
						return null;
					}
					activate(token, key, loaded);
				}
				catch (IOException | RuntimeException ex)
				{
					fail(token, "Cannot read profile. Original kept.");
				}
				return null;
			}, executor);
		}

		/** Resolve grind item names on the client thread before sending the save summaries to Swing. */
		void compare(int token, String key, ProfileSync channel, List<String> copies, List<Integer> grinds)
		{
			if (active != this || generation != token || channel != sync || !key.equals(configs.getRSProfileKey()))
			{
				return;
			}
			for (int i = 0; i < grinds.size(); i++)
			{
				int id = grinds.get(i);
				if (id > 0 && id < client.getItemCount())
				{
					String name = items.getItemComposition(id).getMembersName();
					copies.set(i, copies.get(i).replace("Grind #" + id, name));
				}
			}
			SwingUtilities.invokeLater(() ->
			{
				if (active == this && generation == token)
				{
					displayConflict(token, key, channel, copies);
				}
			});
		}

		/** Pause tracking and let the player choose a history in the sidebar. */
		private void displayConflict(int token, String key, ProfileSync channel, List<String> copies)
		{
			panel.update(null, "Different saves found");
			dashboard.receive(null, "Compare saves in the Main Man Mode sidebar");
			panel.compare(copies, index -> clientThread.invokeLater(() -> resolve(token, key, channel, index)));
		}

		/**
		 * Queue the selected save for backup and activation. A new generation prevents older callbacks
		 * from winning.
		 */
		void resolve(int token, String key, ProfileSync channel, int index)
		{
			if (active != this || generation != token || channel != sync || !key.equals(configs.getRSProfileKey()))
			{
				return;
			}
			int selectedToken = ++generation;
			showSyncWarning(selectedToken, "Saving your selection…");
			io = io.handleAsync((unused, error) ->
			{
				if (active != this || generation != selectedToken)
				{
					return null;
				}
				try
				{
					Rebuild selected = channel.resolve(getPluginDirectory(), index);
					showSyncWarning(selectedToken, channel.warning);
					if (selected != null)
					{
						activate(selectedToken, key, selected);
					}
					else
					{
						fail(selectedToken, "Tracking paused. Reopen RuneLite.");
					}
				}
				catch (IOException | RuntimeException ex)
				{
					showSyncWarning(selectedToken, "Could not finish saving. Restart RuneLite to check your copies.");
					fail(selectedToken, "Tracking paused");
				}
				return null;
			}, executor);
		}

		/** Install the loaded journal only if the character and load generation still match. */
		void activate(int token, String key, Rebuild loaded)
		{
			clientThread.invokeLater(() ->
			{
				if (active == this && token == generation && key.equals(configs.getRSProfileKey()))
				{
					state = loaded;
					resetSession();
					if (ready())
					{
						publish(false);
					}
				}
			});
		}

		/** Send the warning to Swing unless another profile load has already started. */
		void showSyncWarning(int token, String message)
		{
			SwingUtilities.invokeLater(() ->
			{
				if (active == this && generation == token)
				{
					panel.syncWarning(message);
				}
			});
		}

		/** Release the affected profile and display the error without replacing its saved journal. */
		void fail(int token, String message)
		{
			clientThread.invokeLater(() ->
			{
				if (active == this && generation == token)
				{
					releaseProfile();
					display(null, message);
				}
			});
		}

		/**
		 * Queue a full journal for storage and sync. A pending writer can pick up a newer snapshot before
		 * it starts.
		 */
		void save()
		{
			int token = generation;
			String key = profile;
			ProfileStore.PendingSave queue = pendingSave;
			ProfileSync channel = sync;
			if (!queue.offer(state.historySnapshot()))
			{
				return;
			}
			io = io.handleAsync((unused, error) ->
			{
				try
				{
					var dir = getPluginDirectory();
					List<Rebuild.Event> history = queue.claim();
					ProfileStore.save(dir, key, history);
					if (channel.warning == null)
					{
						channel.publish(dir, history);
						if (channel.warning != null)
						{
							showSyncWarning(token, channel.warning);
						}
					}
				}
				catch (IOException | RuntimeException ex)
				{
					fail(token, "Save failed. Changes may be lost.");
				}
				return null;
			}, executor);
		}

		/**
		 * Read completed quests or diaries on the client thread and preview rewards without overriding
		 * manual decisions.
		 */
		void scanRewards(View source, boolean diaries)
		{
			int token = generation;
			clientThread.invokeLater(() ->
			{
				if (!ready() || generation != token || state.run == 0 || source.run != state.run)
				{
					return;
				}
				List<Reward> rewards = diaries ? DiaryReward.scan(client::getVarbitValue)
					: QuestReward.scan(state, quest -> quest.getState(client));
				rewards.removeIf(reward -> state.permissions.containsKey(reward.id));
				Map<Integer, String> labels = new HashMap<>();
				Map<Integer, AsyncBufferedImage> sprites = new HashMap<>();
				for (Reward reward : rewards)
				{
					labels.put(reward.id, items.getItemComposition(reward.id).getMembersName());
					sprites.put(reward.id, itemCache.image(reward.id));
				}
				SwingUtilities.invokeLater(() ->
				{
					if (active == this && generation == token)
					{
						dashboard.rewardPreview(source, diaries, rewards, labels, sprites);
					}
				});
			});
		}

		private int activeTicks;

		/** Record elapsed ticks against the current grind before an action can change or finish it. */
		void flushTicks()
		{
			if (activeTicks > 0 && state.grind != 0)
			{
				state.apply(Rebuild.Event.action(Rebuild.Kind.ACTIVE_TICKS, state.grind, activeTicks, "", ""));
			}
			activeTicks = 0;
		}

		/** Discard account-specific state and cached names before another login. */
		void releaseProfile()
		{
			state = null;
			loot = null;
			containers = null;
			snapshots.clear();
			gearOverlay.setGear(Map.of());
			offers.reset();
			itemCache.clearProfile();
		}

		/** Restart temporary loot and container tracking after loading a profile or changing runs. */
		void resetSession()
		{
			activeTicks = 0;
			itemCache.clearRun();
			snapshots.clear();
			offers.reset();
			state.grinds.newSession();
			loot = new LootSession();
			insideGauntlet = false;
			containers = new ContainerTracker(client, items, gearOverlay);
			if (state.run > 0 && ready())
			{
				baseline();
			}
		}

		/**
		 * Latch Gauntlet entry immediately. Exit is handled at the end of a tick when normal gear has
		 * returned.
		 */
		boolean inGauntlet()
		{
			if (!insideGauntlet && client.getVarbitValue(VarbitID.PLAYER_IN_GAUNTLET) != 0)
			{
				insideGauntlet = true;
				gearOverlay.setGear(Map.of());
			}
			return insideGauntlet;
		}

		/** Record existing gear and inventory as the starting point for future gains outside the Gauntlet. */
		private void baseline()
		{
			if (!inGauntlet())
			{
				containers.baseline(loot.possessions, state);
			}
		}

		/** Restore container tracking after exit and match confirmed chest claims to inventory deposits. */
		void checkGauntlet()
		{
			if (inGauntlet())
			{
				// Wait until the end of the exit tick for both real containers to return.
				if (client.getVarbitValue(VarbitID.PLAYER_IN_GAUNTLET) == 0)
				{
					insideGauntlet = false;
					containers = new ContainerTracker(client, items, gearOverlay);
					if (state.run > 0)
					{
						baseline();
						dirty = true;
					}
				}
				return;
			}
			if (!loot.gauntlet.watching())
			{
				return;
			}
			int tick = client.getTickCount();
			String source = loot.gauntlet.claim(tick, client.getVarbitValue(VarbitID.GAUNTLET_REWARD_AVAILABLE) != 0);
			if (source == null)
			{
				return;
			}
			List<LootSession.Stack> stacks = new ArrayList<>();
			loot.possessions.deposits(tick).forEach((raw, quantity) ->
			{
				int id = Gear.canonicalize(items, raw);
				stacks.add(new LootSession.Stack(raw, id, quantity, items.getItemPrice(id), Gear.matches(items, id)));
			});
			if (!stacks.isEmpty())
			{
				flushTicks();
				if (loot.receive(state, tick, System.currentTimeMillis(), source, stacks, RewardSource.DIRECT, config.autoPickups()))
				{
					publish(true);
				}
			}
		}

		/** Refresh overlays and Swing from the same snapshot. Only journal changes need a disk write. */
		void publish(boolean persist)
		{
			dirty = false;
			if (state.run > 0)
			{
				Set<Integer> warnings = insideGauntlet ? Set.of() : loot.possessions.warnings(containers.locked(state), client.getTickCount());
				if (config.warnLocked() && !warnings.isEmpty())
				{
					String worn = warnings.stream().map(i -> items.getItemComposition(i).getMembersName())
						.collect(Collectors.joining(", "));
					client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Main Man Mode: Locked equipment — " + worn, null);
				}
			}
			if (persist)
			{
				save();
			}
			View previous = overlay.view;
			itemCache.prepare(state, loot, previous);

			// A dialog may stay open through logout or a new run. Check both identifiers
			// on the client thread before letting a callback touch the live journal.
			int token = generation;
			int run = state.run;
			Consumer<Consumer<Rebuild>> edit = action -> clientThread.invokeLater(() ->
			{
				if (ready() && generation == token && state.run == run)
				{
					try
					{
						flushTicks();
						action.accept(state);
						if (state.run != run)
						{
							resetSession();
						}
						publish(true);
					}
					catch (IllegalArgumentException | ArithmeticException ex)
					{
						alert(token, "Action rejected. Check the current state and available eligible GP.");
					}
				}
			});
			View sameRun = previous != null && previous.run == state.run ? previous : null;
			View view = new View(client.getLocalPlayer().getName(), state, loot,
				itemCache.namesFor(sameRun), itemCache.imagesFor(sameRun), edit,
				query -> clientThread.invokeLater(() ->
				{
					if (ready() && generation == token && state.run == run)
					{
						search(query, edit);
					}
				}), (source, query, callback) ->
				{
					Object draft = dashboard.draft;
					clientThread.invokeLater(() ->
					{
						if (ready() && generation == token && state.run == run && draft != null && draft == dashboard.draft)
						{
							StartingItems.Result result = snapshots.read(source, query, draft, state.catalog);
							SwingUtilities.invokeLater(() ->
							{
								if (active == this && generation == token && draft == dashboard.draft)
								{
									callback.accept(result);
								}
							});
						}
					});
				}, ids -> clientThread.invokeLater(() ->
				{
					if (ready() && generation == token && state.run == run && itemCache.loadImages(ids))
					{
						publish(false);
					}
				}));
			display(view, "Start a run");
		}

		/** Show a rejected action on Swing only while the originating profile is active. */
		void alert(int token, String message)
		{
			SwingUtilities.invokeLater(() ->
			{
				if (active == this && generation == token)
				{
					dashboard.alert(message);
				}
			});
		}

		/** Look up a numeric ID or up to 40 name matches and send the canonical choices to Swing. */
		void search(String query, Consumer<Consumer<Rebuild>> edit)
		{
			Map<Integer, String> matches = new LinkedHashMap<>();
			if (query.matches("[0-9]{1,8}"))
			{
				int raw = Integer.parseInt(query);
				if (raw > 0 && raw < client.getItemCount())
				{
					int id = Gear.canonicalize(items, raw);
					String name = items.getItemComposition(id).getMembersName();
					if (name != null && !name.equalsIgnoreCase("null"))
					{
						matches.put(id, name);
					}
				}
			}
			else if (query.length() >= 2)
			{
				items.search(query).stream().limit(40).forEach(p -> matches.put(Gear.canonicalize(items, p.getId()), p.getName()));
			}
			Map<Integer, AsyncBufferedImage> sprites = new HashMap<>();
			for (int id : matches.keySet())
			{
				sprites.computeIfAbsent(id, i -> items.getImage(i));
			}
			int token = generation;
			SwingUtilities.invokeLater(() ->
			{
				if (active == this && generation == token)
				{
					dashboard.choose(matches, sprites, edit);
				}
			});
		}
	}
}
