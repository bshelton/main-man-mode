package com.lumbylabs.mainmanmode;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.DefaultListCellRenderer;
import javax.swing.ImageIcon;
import javax.swing.JList;
import javax.swing.ListSelectionModel;
import javax.swing.JDialog;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.util.AsyncBufferedImage;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;

/** Owns the Swing window and routes snapshots to the selected tab on the event dispatch thread. */
final class Dashboard extends JPanel
{
	private static final Color GOLD = new Color(240, 192, 105);
	private static final Color GREEN = new Color(115, 214, 165);
	private final ConfigManager configs;
	private JFrame frame;
	private final JLabel title = new JLabel();
	private final JLabel stats = new JLabel();
	private final JButton clear = button("Clear run", this::clearRun);
	private final JButton start = button("Start run", this::setup);
	private final JTabbedPane tabs = new JTabbedPane();
	private final JPanel cards = new JPanel();
	private static final int PAGE_SIZE = 24;
	private int pageIndex;
	private final JPanel paging = row();
	private final JLabel pageLabel = new JLabel();
	private final JButton previousPage = button("Previous", () -> changePage(-1));
	private final JButton nextPage = button("Next", () -> changePage(1));
	private final LootReview review = new LootReview();
	private final JTextField search = new JTextField(16);
	private final JComboBox<String> filter = new JComboBox<>(new String[]{"All tracked", "Unlocked", "Locked", "Goals"});
	private final JComboBox<String> style = new JComboBox<>(new String[]{"All styles", "Melee", "Ranged", "Magic"});
	private final JComboBox<String> slot = new JComboBox<>();
	private final JComboBox<String> owned = new JComboBox<>(new String[]{"Any ownership", "Seen", "Absent", "Unknown"});
	private final DropSourcesPanel drops = new DropSourcesPanel();
	private final GoalsPanel goals = new GoalsPanel(() ->
	{
		resetFilters();
		tabs.setSelectedIndex(0);
		search.requestFocusInWindow();
	}, this::showDrops);
	private final HistoryPanel history = new HistoryPanel();
	private final FinancePanel finances;
	private View view;
	private View deferred;
	private final boolean[] stale = new boolean[5];
	/** Build the dashboard tabs and connect their actions to the client-thread lookup callbacks. */
	Dashboard(ConfigManager configs, Consumer<View> scan, Consumer<View> scanDiaries,
		FinancePanel.PriceLookup lookup)
	{
		super(new BorderLayout(0, 14));
		this.configs = configs;
		setBorder(BorderFactory.createEmptyBorder(16, 18, 16, 18));
		JPanel header = new JPanel(new BorderLayout(0, 12));
		title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
		title.setForeground(GOLD);
		header.setOpaque(true);
		header.setBackground(RunSetup.SURFACE);
		header.setBorder(BorderFactory.createEmptyBorder(4, 10, 9, 8));
		stats.setForeground(Color.WHITE);
		header.add(title, BorderLayout.CENTER);
		JPanel runActions = row();
		runActions.setOpaque(false);
		JButton quests = button("Scan quest rewards", () ->
		{
			if (view != null && view.run > 0)
			{
				scan.accept(view);
			}
		});
		runActions.add(clear);
		runActions.add(start);
		header.add(runActions, BorderLayout.EAST);
		header.add(stats, BorderLayout.SOUTH);
		add(header, BorderLayout.NORTH);
		JPanel controls = row();
		JLabel searchLabel = new JLabel("Search");
		searchLabel.setLabelFor(search);
		controls.add(searchLabel);
		filter.getAccessibleContext().setAccessibleName("Permission or goal");
		slot.getAccessibleContext().setAccessibleName("Equipment slot");
		owned.getAccessibleContext().setAccessibleName("Ownership");
		style.getAccessibleContext().setAccessibleName("Combat style");
		controls.add(search);
		controls.add(filter);
		controls.add(button("Track another item", this::lookup));
		JScrollPane equipment = gridScroll(cards);
		JPanel selectors = row();
		slot.addItem("All slots");
		for (EquipmentInventorySlot value : EquipmentInventorySlot.values())
		{
			if (value != EquipmentInventorySlot.ARMS && value != EquipmentInventorySlot.HAIR && value != EquipmentInventorySlot.JAW)
			{
				slot.addItem(GearFilter.label(value));
			}
		}
		slot.addItem("Unknown");
		style.setToolTipText("Positive attack, strength or damage bonuses. Hybrid items may match several styles.");
		owned.setToolTipText("Last seen in inventory, equipment or bank. Open your bank to check absent gear.");
		selectors.add(style);
		selectors.add(slot);
		selectors.add(owned);
		selectors.add(button("Reset filters", this::resetFilters));
		JPanel filters = new JPanel(new GridLayout(2, 1));
		filters.add(controls);
		filters.add(selectors);
		JPanel equipmentPage = page(filters, equipment);
		paging.add(previousPage);
		paging.add(pageLabel);
		paging.add(nextPage);
		JPanel footer = new JPanel(new BorderLayout());
		JPanel imports = row();
		imports.add(quests);
		imports.add(button("Scan diary rewards", () ->
		{
			if (view != null && view.run > 0)
			{
				scanDiaries.accept(view);
			}
		}));
		footer.add(imports, BorderLayout.WEST);
		footer.add(paging, BorderLayout.CENTER);
		equipmentPage.add(footer, BorderLayout.SOUTH);
		tabs.addTab("Equipment", equipmentPage);
		tabs.addTab("Loot", review);
		finances = new FinancePanel(this, lookup);
		tabs.addTab("Finances", finances);
		tabs.addTab("Goals", goals);
		tabs.addTab("History", history);
		tabs.addTab("Drop sources", drops);
		add(tabs, BorderLayout.CENTER);
		watch(search, this::resetPage);
		tabs.addChangeListener(e -> renderSelected());
		for (JComboBox<String> selector : List.of(filter, style, slot, owned))
		{
			selector.addActionListener(e -> resetPage());
		}
		equipment.getViewport().addComponentListener(new ComponentAdapter()
		{
			@Override
			public void componentResized(ComponentEvent event)
			{
				int columns = Math.max(1, equipment.getViewport().getWidth() / 210);
				if (!(cards.getLayout() instanceof GridLayout) || ((GridLayout) cards.getLayout()).getColumns() != columns)
				{
					cards.setLayout(new GridLayout(0, columns, 10, 10));
					cards.revalidate();
				}
			}
		});
		cards.setLayout(new GridLayout(0, 4, 10, 10));
	}

	/** Create a left-aligned strip of controls with the spacing used throughout the dashboard. */
	static JPanel row()
	{
		return new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
	}

	/** Let the viewport determine card width so long names cannot force horizontal scrolling. */
	static JScrollPane gridScroll(JPanel grid)
	{
		// Let the viewport size the cards horizontally even with long item names.
		JPanel body = new JPanel(new BorderLayout())
		{
			@Override
			public Dimension getPreferredSize()
			{
				return new Dimension(0, super.getPreferredSize().height);
			}
		};
		body.add(grid, BorderLayout.NORTH);
		JScrollPane scroll = new JScrollPane(body, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
			JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getVerticalScrollBar().setUnitIncrement(24);
		return scroll;
	}

	/** Keep the controls visible above the scrolling body of a tab. */
	private static JPanel page(JPanel controls, JScrollPane body)
	{
		JPanel panel = new JPanel(new BorderLayout());
		panel.add(controls, BorderLayout.NORTH);
		panel.add(body, BorderLayout.CENTER);
		return panel;
	}

	/** Refresh after any edit to a search field, including pastes and programmatic resets. */
	static void watch(JTextField field, Runnable refresh)
	{
		field.getDocument().addDocumentListener(new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e) { refresh.run(); }
			public void removeUpdate(DocumentEvent e) { refresh.run(); }
			public void changedUpdate(DocumentEvent e) { refresh.run(); }
		});
	}

	/** Bind a Swing button to an action that does not need the original click event. */
	static JButton button(String label, Runnable action)
	{
		JButton button = new JButton(label);
		button.addActionListener(e -> action.run());
		return button;
	}

	/** Restore the window on an available screen and apply the newest snapshot received while hidden. */
	void open()
	{
		if (frame == null)
		{
			frame = new JFrame("Main Man Mode");
			frame.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
			frame.setMinimumSize(new Dimension(760, 470));
			frame.setSize(1000, 740);
			frame.setLocationByPlatform(true);
			Rectangle saved = configs.getConfiguration(MainManModeConfig.GROUP, "bounds", Rectangle.class);
			if (saved != null && Arrays.stream(GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
				.anyMatch(device -> device.getDefaultConfiguration().getBounds().contains(saved.x + 40, saved.y + 15)))
			{
				frame.setBounds(saved);
			}
			frame.setContentPane(this);
			frame.addComponentListener(new ComponentAdapter()
			{
				@Override
				public void componentHidden(ComponentEvent event)
				{
					saveBounds();
					drops.release();
				}
			});
		}
		if (deferred != null)
		{
			update(deferred, "");
		}
		if (tabs.getSelectedComponent() == drops)
		{
			drops.load();
		}
		frame.setVisible(true);
		frame.toFront();
	}

	/** Remember normal window bounds so maximization does not overwrite the preferred size. */
	private void saveBounds()
	{
		if (frame != null && frame.getExtendedState() == JFrame.NORMAL)
		{
			configs.setConfiguration(MainManModeConfig.GROUP, "bounds", frame.getBounds());
		}
	}

	/** Release the drop browser and setup draft before disposing of the native window. */
	void dispose()
	{
		drops.release();
		closeSetup();
		if (frame != null)
		{
			saveBounds();
			frame.dispose();
			frame = null;
		}
	}

	/**
	 * Keep only the newest snapshot while hidden. Logout and an open setup dialog require immediate
	 * updates.
	 */
	void receive(View next, String message)
	{
		if (next != null && (frame == null || !frame.isShowing()) && setupWindow == null)
		{
			deferred = next;
			return;
		}
		update(next, message);
	}

	/** Reset controls when the player or run changes and mark the tabs affected by the new snapshot. */
	void update(View next, String message)
	{
		deferred = null;
		View previous = view;
		view = next;
		boolean reset = previous == null || view == null || previous.run != view.run || !previous.player.equals(view.player);
		if (reset && previous != null)
		{
			closeSetup();
			review.showView(null);
			finances.clear();
			goals.showView(null);
			drops.release();
			history.showView(null);
			cards.removeAll();
			resetFilters();
			tabs.setSelectedIndex(0);
		}
		if (setupWindow != null && view != null)
		{
			((RunSetup) setupWindow.getContentPane()).updateImages(view);
		}
		boolean ready = view != null && view.run > 0;
		title.setText(view == null ? message : view.player + (ready ? "    /    Run " + view.run + "    /    " + view.rule : ""));
		title.setToolTipText(title.getText());
		start.setVisible(view != null);
		start.setText(ready ? "New run" : "Start run");
		clear.setVisible(ready);
		boolean archived = !ready && view != null && view.runCount > 0;
		tabs.setVisible(ready || archived);
		for (int i = 0; i < tabs.getTabCount(); i++)
		{
			tabs.setEnabledAt(i, i == 4 || (ready && (i != 2 || view.wallet)));
		}
		if (archived)
		{
			tabs.setTitleAt(1, "Loot");
			tabs.setSelectedIndex(4);
		}
		stats.setText(ready ? view.progress + " unlocked    |    " + (view.wallet ? view.gp + " GP available    |    " : "")
			+ "Session est.   " + view.loot + " dropped   ·   " + view.picked + " picked up    |    " + view.current()
			: view == null ? "" : "Choose starting GP and unlocks from your bank, inventory, equipment or Collection Log.");
		stats.setToolTipText(stats.getText());
		if (view == null)
		{
			return;
		}
		// Mark hidden tabs for later. Only the selected tab should rebuild its Swing components.
		boolean imagesChanged = reset || previous.images.size() != view.images.size();
		boolean lootChanged = reset || previous.pending != view.pending || previous.lots != view.lots;
		boolean journalChanged = reset;
		boolean moneyChanged = reset;
		for (int i = reset ? view.history.size() : previous.history.size(); i < view.history.size(); i++)
		{
			Rebuild.Kind kind = view.history.get(i).kind;
			journalChanged |= kind != ACTIVE_TICKS && kind != GRIND_LOOT && kind != LOOT && kind != PENDING;
			moneyChanged |= WalletLedger.isTransaction(kind);
		}
		stale[0] |= imagesChanged || !view.catalog.equals(previous.catalog) || !view.permissions.equals(previous.permissions)
			|| !view.goals.equals(previous.goals) || view.grind != previous.grind
			|| !previous.possessions.equals(view.possessions) || previous.equipment.size() != view.equipment.size();
		stale[1] |= imagesChanged || lootChanged || !view.picked.equals(previous.picked) || !view.loot.equals(previous.loot)
			|| !view.permissions.equals(previous.permissions) || !view.catalog.equals(previous.catalog);
		stale[2] |= imagesChanged || moneyChanged || previous.reserved != view.reserved;
		stale[3] |= imagesChanged || view.grind != previous.grind || previous.balance != view.balance || !view.queue.equals(previous.queue);
		stale[4] |= journalChanged || imagesChanged;
		tabs.setToolTipTextAt(2, ready && !view.wallet ? "This legacy run has no wallet or savings." : null);
		tabs.setTitleAt(3, ready ? "Goals (" + view.goals.size() + ")" : "Goals");
		renderSelected();
	}

	/** Refresh the visible tab on demand. Profit can change independently of wallet transactions. */
	private void renderSelected()
	{
		if (tabs.getSelectedComponent() == drops)
		{
			drops.load();
			return;
		}
		int selected = tabs.getSelectedIndex();
		if (selected == 2 && view != null && view.wallet)
		{
			finances.showView(view, stale[selected]);
			stale[selected] = false;
			return;
		}
		if (view == null || selected < 0 || !stale[selected])
		{
			return;
		}
		stale[selected] = false;
		switch (selected)
		{
			case 0: refreshCards(); break;
			case 1: review.showView(view); break;
			case 3: goals.showView(view); break;
			case 4: history.showView(view); break;
		}
	}

	/** Clear the equipment search and restore each selector to its first option. */
	private void resetFilters()
	{
		search.setText("");
		for (JComboBox<String> selector : List.of(filter, style, slot, owned))
		{
			selector.setSelectedIndex(0);
		}
	}

	/** Return to the first equipment page after a filter changes. */
	private void resetPage()
	{
		pageIndex = 0;
		refreshCards();
	}

	/** Move by the requested number of pages and scroll back to the first card. */
	private void changePage(int delta)
	{
		pageIndex += delta;
		refreshCards();
		cards.scrollRectToVisible(new Rectangle(0, 0, 1, 1));
	}

	/** Filter the catalog, render the current page and request missing sprites through the view. */
	private void refreshCards()
	{
		cards.removeAll();
		paging.setVisible(false);
		if (view != null && view.run > 0)
		{
			List<Integer> matches = new ArrayList<>();
			int choice = filter.getSelectedIndex();
			String term = search.getText().trim().toLowerCase(Locale.ROOT);
			for (int id : view.catalog)
			{
				if ((!view.name(id).toLowerCase(Locale.ROOT).contains(term) && !String.valueOf(id).contains(term))
					|| (choice == 1 && !view.unlocked(id)) || (choice == 2 && view.unlocked(id))
					|| (choice == 3 && !view.goals.contains(id))
					|| !view.equipment.getOrDefault(id, GearFilter.UNKNOWN).matches((String) slot.getSelectedItem(),
						style.getSelectedIndex(), owned.getSelectedIndex(), view.possessions, id))
				{
					continue;
				}
				matches.add(id);
			}
			int pages = Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE);
			pageIndex = Math.min(pageIndex, pages - 1);
			paging.setVisible(pages > 1);
			pageLabel.setText("Page " + (pageIndex + 1) + " of " + pages);
			previousPage.setEnabled(pageIndex > 0);
			nextPage.setEnabled(pageIndex + 1 < pages);
			int from = pageIndex * PAGE_SIZE;
			List<Integer> visible = matches.subList(from, Math.min(matches.size(), from + PAGE_SIZE));
			for (int id : visible)
			{
				cards.add(card(view, id));
			}
			List<Integer> missing = new ArrayList<>();
			for (int id : visible)
			{
				if (!view.images.containsKey(id))
				{
					missing.add(id);
				}
			}
			if (!missing.isEmpty())
			{
				view.loadImages.accept(missing);
			}
			if (cards.getComponentCount() == 0)
			{
				cards.add(new JLabel("No matching gear."));
			}
		}
		cards.revalidate();
		cards.repaint();
	}

	/** Open the drop browser at the item selected in Equipment or Goals. */
	private void showDrops(int id)
	{
		drops.select(id, view.name(id));
		tabs.setSelectedComponent(drops);
	}

	/** Build one equipment card with its ownership, permission and allowed actions for this snapshot. */
	private JPanel card(View v, int id)
	{
		JPanel card = new JPanel(new BorderLayout(0, 8));
		card.setBackground(new Color(40, 43, 49));
		card.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
		JLabel sprite = new JLabel("", SwingConstants.CENTER);
		AsyncBufferedImage image = v.images.get(id);
		if (image == null)
		{
			sprite.setText("Image unavailable");
			sprite.setForeground(RunSetup.MUTED);
		}
		else
		{
			image.addTo(sprite);
		}
		card.add(sprite, BorderLayout.NORTH);
		JPanel text = new JPanel(new GridLayout(0, 1, 0, 4));
		text.setOpaque(false);
		JLabel name = new JLabel(v.name(id), SwingConstants.CENTER);
		name.setForeground(v.goals.contains(id) ? GOLD : Color.WHITE);
		name.setToolTipText(v.name(id) + " (#" + id + ")");
		text.add(name);
		boolean allowed = v.unlocked(id);
		Rebuild.Event event = v.permissions.get(id);
		String status = "";
		if (allowed)
		{
			switch (event.kind)
			{
				case BANK_IMPORT: status = event.note; break;
				case COLLECTION_LOG_IMPORT: status = "Collection log"; break;
				case DIARY_REWARD:
				case QUEST_REWARD: status = event.note; break;
				case GE_BUY: status = "Funded purchase"; break;
				case STARTER: status = "Starter"; break;
				case PICKUP_VALUE:
				case PICKUP:
				case CONFIRM_DROP: status = "Confirmed drop"; break;
				default: status = "Manual";
			}
		}
		JLabel state = new JLabel(allowed ? "Unlocked · " + status : event == null ? "Locked" : "Locked · Revoked", SwingConstants.CENTER);
		state.setToolTipText(state.getText());
		state.setForeground(allowed ? GREEN : Color.LIGHT_GRAY);
		text.add(state);
		JLabel owned = RunSetup.label(v.possessions.describe(id), 11, RunSetup.MUTED);
		owned.setHorizontalAlignment(SwingConstants.CENTER);
		owned.setToolTipText("Last observed quantities this session. ? means unseen. Bank counts may be stale.");
		text.add(owned);
		card.add(text, BorderLayout.CENTER);
		JPanel actions = new JPanel(new GridLayout(0, 1, 0, 4));
		actions.setOpaque(false);
		for (ItemAction action : ItemAction.options(v, id))
		{
			actions.add(button(action.label, () -> itemAction(v, id, v.name(id), action)));
		}
		actions.add(button("Drop sources", () -> showDrops(id)));
		card.add(actions, BorderLayout.SOUTH);
		return card;
	}

	/** Ask the player which completed rewards to import. Discard results for a different run or player. */
	void rewardPreview(View source, boolean diaries, List<Reward> rewards, Map<Integer, String> labels,
		Map<Integer, AsyncBufferedImage> sprites)
	{
		if (view == null || view.run != source.run || !source.player.equals(view.player) || frame == null || !frame.isShowing())
		{
			return;
		}
		if (rewards.isEmpty())
		{
			JOptionPane.showMessageDialog(frame, "No new rewards from the " + (diaries ? "achievement diaries" : QuestReward.REWARDS.size() + " supported quests")
				+ ". Manual re-locks are preserved.");
			return;
		}
		JPanel rows = new JPanel(new GridLayout(0, 1, 0, 4));
		List<JCheckBox> choices = new ArrayList<>();
		for (Reward reward : rewards)
		{
			JPanel row = row();
			JCheckBox selected = new JCheckBox();
			selected.setSelected(true);
			selected.getAccessibleContext().setAccessibleName(labels.get(reward.id));
			choices.add(selected);
			row.add(selected);
			JLabel sprite = new JLabel();
			sprite.setPreferredSize(new Dimension(36, 32));
			sprites.get(reward.id).addTo(sprite);
			row.add(sprite);
			row.add(new JLabel(labels.get(reward.id) + "   |   " + reward.label));
			rows.add(row);
		}
		JScrollPane list = new JScrollPane(rows);
		list.setPreferredSize(new Dimension(505, Math.min(360, rows.getPreferredSize().height + 6)));
		if (confirm(diaries ? "Unlock diary rewards" : "Unlock quest rewards", new Object[]{
			diaries ? "Highest completed tiers. Keep only rewards you have claimed."
				: "Unlock selected rewards from completed quests in this run?", list,
			"Unlocks only. Your GP stays the same."}))
		{
			List<Reward> selected = new ArrayList<>();
			for (int i = 0; i < choices.size(); i++)
			{
				if (choices.get(i).isSelected())
				{
					selected.add(rewards.get(i));
				}
			}
			source.edit.accept(state -> selected.forEach(reward -> reward.grant(state)));
		}
	}

	/** Collect a reason for manual permission changes and submit the action through its original view. */
	private void itemAction(View v, int id, String name, ItemAction action)
	{
		String reason = "";
		if (action == ItemAction.UNLOCK || action == ItemAction.LOCK)
		{
			JTextField note = new JTextField();
			String title = action == ItemAction.UNLOCK ? "Unlock" : "Re-lock";
			if (!confirm(title, new Object[]{
				new ChangeCard(v, id, name, action == ItemAction.UNLOCK ? "Locked   →   Unlocked" : "Unlocked   →   Locked"),
				"Optional note", note}))
			{
				return;
			}
			reason = note.getText().trim();
		}
		String decision = reason;
		v.edit.accept(s -> action.apply(s, id, name, decision));
	}

	volatile Object draft;
	private JDialog setupWindow;

	/** Invalidate pending scans before disposing of the draft window. */
	private void closeSetup()
	{
		draft = null;
		if (setupWindow != null)
		{
			setupWindow.dispose();
			setupWindow = null;
		}
	}

	/** Confirm the archive operation using the balances of the run the player is viewing. */
	private void clearRun()
	{
		View current = view;
		if (current == null || current.run == 0)
		{
			return;
		}
		Object[] message = {
			new ChangeCard(current, current.grind > 0 ? current.grind : ItemID.COINS,
				"Run " + current.run + "   ·   " + current.rule, current.progress + " unlocked   ·   " + current.goals.size() + " goals"),
			current.wallet ? new ChangeCard(current, ItemID.COINS, "Wallet resets",
				String.format("%,d GP available   ·   %,d saved   ·   %,d held", current.balance, current.savedGp, current.reserved)) : "",
			"End this run and archive its history? In-game items stay untouched."
		};
		if (JOptionPane.showOptionDialog(frame, message, "Clear current run?",
			JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null,
			new String[]{"Clear run", "Cancel"}, "Cancel") == 0)
		{
			current.edit.accept(Rebuild::clearRun);
		}
	}

	/** Open the starting-item review and give its asynchronous scans a unique draft identity. */
	private void setup()
	{
		if (setupWindow != null && setupWindow.isDisplayable())
		{
			setupWindow.toFront();
			return;
		}
		draft = new Object();
		JDialog dialog = new JDialog(frame, "New run for " + view.player, false);
		setupWindow = dialog;
		dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
		dialog.addWindowListener(new java.awt.event.WindowAdapter()
		{
			@Override
			public void windowClosed(java.awt.event.WindowEvent event)
			{
				if (setupWindow == dialog)
				{
					draft = null;
					setupWindow = null;
				}
			}
		});
		dialog.setContentPane(new RunSetup(view));
		dialog.setMinimumSize(new Dimension(880, 660));
		dialog.setSize(990, 720);
		dialog.setLocationRelativeTo(frame);
		dialog.setVisible(true);
	}

	/** Ask for a priced item name or ID and delegate the search to the client thread. */
	private void lookup()
	{
		View v = view;
		String query = JOptionPane.showInputDialog(frame, "Search priced items by name or enter an item ID");
		if (query != null && !query.isBlank())
		{
			v.search.accept(query.trim());
		}
	}

	/** Render canonical item choices with their sprites and allow a single selection. */
	static JList<Integer> itemResults(Map<Integer, String> matches, Map<Integer, AsyncBufferedImage> sprites)
	{
		JList<Integer> list = new JList<>(matches.keySet().toArray(new Integer[0]));
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.setFixedCellHeight(42);
		list.setFixedCellWidth(395);
		list.setVisibleRowCount(Math.min(8, matches.size()));
		list.setSelectedIndex(0);
		Map<Integer, ImageIcon> icons = new java.util.HashMap<>();
		sprites.forEach((id, image) ->
		{
			icons.put(id, new ImageIcon(image));
			image.onLoaded(list::repaint);
		});
		DefaultListCellRenderer renderer = new DefaultListCellRenderer();
		list.setCellRenderer((owner, id, index, selected, focus) ->
		{
			String name = matches.get(id) + " (#" + id + ")";
			JLabel row = (JLabel) renderer.getListCellRendererComponent(owner, name, index, selected, focus);
			row.setIcon(icons.get(id));
			row.setIconTextGap(10);
			return row;
		});
		return list;
	}

	/** Add the chosen item to the catalog without granting permission to use it. */
	void choose(Map<Integer, String> matches, Map<Integer, AsyncBufferedImage> sprites,
		Consumer<Consumer<Rebuild>> edit)
	{
		if (matches.isEmpty())
		{
			alert("No results. Try a more specific name or numeric ID.");
			return;
		}
		JList<Integer> list = itemResults(matches, sprites);
		if (confirm("Track item", new Object[]{"Add a tracked item without granting permission.", new JScrollPane(list)})
			&& list.getSelectedValue() != null)
		{
			int id = list.getSelectedValue();
			edit.accept(s -> s.apply(Rebuild.Event.action(TRACK, id, 0, "", matches.get(id))));
			resetFilters();
			search.setText(String.valueOf(id));
		}
	}

	/** Return true only when the player explicitly accepts the dialog. */
	boolean confirm(String title, Object body)
	{
		return JOptionPane.showOptionDialog(frame != null && frame.isShowing() ? frame : null, body, title,
			JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null, new String[]{title, "Cancel"}, title) == 0;
	}

	/** Display an informational message owned by the dashboard window. */
	void alert(String message)
	{
		JOptionPane.showMessageDialog(frame, message, "Main Man Mode", JOptionPane.INFORMATION_MESSAGE);
	}
}
