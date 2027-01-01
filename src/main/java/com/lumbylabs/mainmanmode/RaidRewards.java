package com.lumbylabs.mainmanmode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;

// Loot Tracker reports the contents on opening, before the player chooses a destination.
// Keep the preview session-local. Only a matching collection action and decrease can pay.
final class RaidRewards
{
	enum Raid
	{
		COX("Chambers of Xeric", InventoryID.RAIDS_REWARDS, InterfaceID.RaidsRewards.BANK,
			InterfaceID.RaidsRewards.BANK_ICON, InterfaceID.RaidsRewards.INVENTORY,
			InterfaceID.RaidsRewards.INVENTORY_ICON, InterfaceID.RaidsRewards.ITEMS),
		TOB("Theatre of Blood", InventoryID.TOB_CHESTS, InterfaceID.TobChests.BANK,
			InterfaceID.TobChests.BANK_ICON, InterfaceID.TobChests.INVENTORY,
			InterfaceID.TobChests.INVENTORY_ICON, InterfaceID.TobChests.ITEMS),
		TOA("Tombs of Amascut", InventoryID.TOA_CHESTS, InterfaceID.ToaChests.BANK,
			InterfaceID.ToaChests.BANK_ICON, InterfaceID.ToaChests.INVENTORY,
			InterfaceID.ToaChests.INVENTORY_ICON, InterfaceID.ToaChests.ITEMS);

		final String name;
		final int container;
		final int bank;
		final int bankIcon;
		final int inventory;
		final int inventoryIcon;
		final int items;

		Raid(String name, int container, int bank, int bankIcon, int inventory, int inventoryIcon, int items)
		{
			this.name = name;
			this.container = container;
			this.bank = bank;
			this.bankIcon = bankIcon;
			this.inventory = inventory;
			this.inventoryIcon = inventoryIcon;
			this.items = items;
		}

		/** Map a Loot Tracker source to its raid chest definition. */
		static Raid source(String name)
		{
			for (Raid raid : values())
			{
				if (raid.name.equals(name))
				{
					return raid;
				}
			}
			return null;
		}
	}

	private final Map<Integer, LootSession.Stack> remaining = new LinkedHashMap<>();
	private Raid raid;
	private int actionTick = -1;
	private int selected;

	/** Retain the stacks offered by the raid chest until the player takes or banks them. */
	void preview(Raid raid, List<LootSession.Stack> stacks)
	{
		if (this.raid == raid)
		{
			return;
		}
		this.raid = raid;
		actionTick = -1;
		remaining.clear();
		for (LootSession.Stack stack : stacks)
		{
			remaining.merge(stack.getRaw(), stack, (a, b) -> withQuantity(a,
				(int) Math.min(Integer.MAX_VALUE, (long) a.getQuantity() + b.getQuantity())));
		}
	}

	/** Remember the claim action and item selection for the next reward container update. */
	void click(int component, String option, int item, int tick)
	{
		actionTick = -1;
		selected = 0;
		if (raid == null || remaining.isEmpty())
		{
			return;
		}
		if (component == raid.items)
		{
			String operation = option == null ? "" : Grinds.normalize(option);
			if (!(operation.startsWith("bank") || operation.startsWith("take") || operation.startsWith("withdraw")))
			{
				return;
			}
			selected = item;
		}
		else if (component != raid.bank && component != raid.bankIcon
			&& component != raid.inventory && component != raid.inventoryIcon)
		{
			return;
		}
		actionTick = tick;
	}

	/** Listen only to the active raid's reward container while it still holds previewed items. */
	boolean watching(int container)
	{
		return raid != null && raid.container == container && !remaining.isEmpty();
	}

	/** Compare remaining stacks with the preview and send verified withdrawals to the loot session. */
	boolean changed(LootSession loot, Rebuild state, int tick, long time, IntUnaryOperator count, boolean auto)
	{
		boolean collect = actionTick >= 0 && tick >= actionTick && tick - actionTick <= 8;
		List<LootSession.Stack> claimed = new ArrayList<>();
		for (Map.Entry<Integer, LootSession.Stack> entry : remaining.entrySet())
		{
			LootSession.Stack stack = entry.getValue();
			int left = Math.max(0, count.applyAsInt(stack.getRaw()));
			if (left < stack.getQuantity())
			{
				if (collect && (selected <= 0 || selected == stack.getRaw()))
				{
					claimed.add(withQuantity(stack, stack.getQuantity() - left));
				}
				entry.setValue(withQuantity(stack, left));
			}
		}
		remaining.values().removeIf(s -> s.getQuantity() == 0);
		if (claimed.isEmpty())
		{
			return false;
		}
		actionTick = -1;
		return loot.receive(state, tick, time, raid.name, claimed, RewardSource.CLAIMED, auto);
	}

	/** Copy the original item's identity and valuation for a partial claim. */
	private static LootSession.Stack withQuantity(LootSession.Stack stack, int quantity)
	{
		return new LootSession.Stack(stack.getRaw(), stack.getId(), quantity, stack.getPrice(), stack.isGear());
	}
}
