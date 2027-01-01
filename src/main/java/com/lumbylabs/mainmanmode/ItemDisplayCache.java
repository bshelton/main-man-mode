package com.lumbylabs.mainmanmode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;
import net.runelite.client.util.AsyncBufferedImage;

/** Client-thread lookups for the dashboard. View copies these maps before Swing reads them. */
final class ItemDisplayCache
{
	private final ItemManager items;
	private final Map<Integer, String> names = new HashMap<>();
	private final Map<Integer, AsyncBufferedImage> images = new HashMap<>();

	/** Use RuneLite's item manager for lookups performed on the client thread. */
	ItemDisplayCache(ItemManager items)
	{
		this.items = items;
	}

	/** Reuse a snapshot from this run when its name count matches. Entries only grow during a run. */
	Map<Integer, String> namesFor(View previous)
	{
		return previous != null && previous.names.size() == names.size() ? previous.names : names;
	}

	/** Reuse the same run's immutable sprite map until another image is requested. */
	Map<Integer, AsyncBufferedImage> imagesFor(View previous)
	{
		return previous != null && previous.images.size() == images.size() ? previous.images : images;
	}

	/** Forget names and sprites when the account changes. */
	void clearProfile()
	{
		names.clear();
		clearRun();
	}

	/** Release sprites while retaining names needed by the account's archived history. */
	void clearRun()
	{
		images.clear();
	}

	/** Resolve a name once per profile for reuse in later snapshots. */
	private void loadName(int id)
	{
		names.computeIfAbsent(id, i -> items.getItemComposition(i).getMembersName());
	}

	/** Request a sprite once and let Swing observe it as it loads. */
	AsyncBufferedImage image(int id)
	{
		return images.computeIfAbsent(id, items::getImage);
	}

	/** A new sprite requires another snapshot. Repeated requests must not trigger a refresh loop. */
	boolean loadImages(List<Integer> ids)
	{
		int before = images.size();
		for (int id : ids)
		{
			loadName(id);
			image(id);
		}
		return images.size() > before;
	}

	/** Resolve catalog names and gear filters, then preload starter sprites and the active goal. */
	void prepare(Rebuild state, LootSession loot, View previous)
	{
		images.computeIfAbsent(ItemID.COINS, i -> items.getImage(i, 10000, false));
		for (int id : state.catalog)
		{
			loadName(id);
			if (!loot.equipment.containsKey(id))
			{
				ItemStats stats = items.getItemStats(id);
				if (stats != null)
				{
					loot.equipment.put(id, GearFilter.of(stats));
				}
			}
			if (Gear.STARTING_CATALOG.contains(id))
			{
				image(id);
			}
		}
		if (state.grind != 0)
		{
			image(state.grinds.activeSprite(state.grind));
		}
		prepareLootNames(state, previous);
	}

	/** Scan pending and collected loot on login. Later snapshots only need newly observed drops. */
	private void prepareLootNames(Rebuild state, View previous)
	{
		if (previous == null)
		{
			for (Rebuild.Event drop : state.pending.values())
			{
				loadName(drop.id);
			}
			for (LootLot lot : state.lots.values())
			{
				loadName(lot.getDrop().id);
			}
			return;
		}
		if (previous.pending == state.pendingSnapshot() && previous.lots == state.lotSnapshot())
		{
			return;
		}
		// Pickups move known items between lists. Only new observations need a name.
		for (int i = previous.history.size(); i < state.history.size(); i++)
		{
			Rebuild.Event event = state.history.get(i);
			if (event.kind == Rebuild.Kind.LOOT || event.kind == Rebuild.Kind.PENDING)
			{
				loadName(event.id);
			}
		}
	}
}
