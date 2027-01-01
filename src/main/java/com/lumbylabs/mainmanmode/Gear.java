package com.lumbylabs.mainmanmode;

import java.util.List;
import java.util.Map;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.ItemComposition;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;

final class Gear
{
	// RuneLite 1.13.10 omits these pairs from ItemManager's worn-item mapping.
	// Restrict aliases to equip transitions so recolours stay independent.
	private static final Map<Integer, Integer> WORN = Map.of(
		ItemID.GRACEFUL_HOOD_FREMENNIK_WORN, ItemID.GRACEFUL_HOOD_FREMENNIK,
		ItemID.GRACEFUL_CAPE_FREMENNIK_WORN, ItemID.GRACEFUL_CAPE_FREMENNIK,
		ItemID.GRACEFUL_TOP_FREMENNIK_WORN, ItemID.GRACEFUL_TOP_FREMENNIK,
		ItemID.GRACEFUL_LEGS_FREMENNIK_WORN, ItemID.GRACEFUL_LEGS_FREMENNIK,
		ItemID.GRACEFUL_GLOVES_FREMENNIK_WORN, ItemID.GRACEFUL_GLOVES_FREMENNIK,
		ItemID.GRACEFUL_BOOTS_FREMENNIK_WORN, ItemID.GRACEFUL_BOOTS_FREMENNIK);

	/** Map known worn aliases to their inventory form while keeping distinct recolours separate. */
	static int inventoryId(int id)
	{
		return WORN.getOrDefault(id, id);
	}

	/** Check whether this inventory item needs a separate worn alias. */
	static boolean hasWornForm(int id)
	{
		return WORN.containsValue(id);
	}

	/** Apply RuneLite's item mapping followed by the plugin's missing worn aliases. */
	static int canonicalize(ItemManager items, int raw)
	{
		return inventoryId(items.canonicalize(raw));
	}

	static final List<Integer> STARTING_CATALOG = List.of(
		ItemID.RUNE_FULL_HELM, ItemID.RUNE_PLATEBODY, ItemID.RUNE_PLATELEGS, ItemID.RUNE_KITESHIELD,
		ItemID.RUNE_SCIMITAR, ItemID.DRAGON_SCIMITAR, ItemID.ABYSSAL_WHIP, ItemID.DRAGON_BOOTS,
		ItemID.AMULET_OF_GLORY, ItemID.MAGIC_SHORTBOW, ItemID.MYSTIC_ROBE_TOP, ItemID.BANDOS_CHESTPLATE);

	/**
	 * Classify gear consistently for purchase restrictions and drops, including items outside the starter
	 * catalog.
	 */
	static boolean matches(ItemManager items, int id)
	{
		if (Gauntlet.temporary(id))
		{
			return false;
		}
		if (STARTING_CATALOG.contains(id) || id == ItemID.ZEAH_BLESSING_EASY || id == ItemID.ZEAH_BLESSING_MEDIUM
			|| id == ItemID.ZEAH_BLESSING_HARD || id == ItemID.ZEAH_BLESSING_ELITE)
		{
			return true;
		}
		ItemStats stats = items.getItemStats(id);
		if (stats != null && stats.getEquipment() != null)
		{
			return isGear(stats);
		}
		ItemComposition item = items.getItemComposition(id);
		return hasEquipAction(item.isStackable(), item.getInventoryActions());
	}

	/** Require equipment metadata and exclude ammunition from the gear rules. */
	static boolean isGear(ItemStats stats)
	{
		return stats != null && stats.isEquipable() && stats.getEquipment() != null
			&& stats.getEquipment().getSlot() != EquipmentInventorySlot.AMMO.getSlotIdx();
	}

	/** Use inventory options as a fallback for nonstackable items missing equipment metadata. */
	static boolean hasEquipAction(boolean stackable, String[] actions)
	{
		// Avoid treating stacks of ammunition as gear when slot metadata is missing.
		if (!stackable && actions != null)
		{
			for (String action : actions)
			{
				if (equipAction(action))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Recognize the equipment verbs used by supported item menus. */
	static boolean equipAction(String action)
	{
		return "Wear".equalsIgnoreCase(action) || "Wield".equalsIgnoreCase(action) || "Equip".equalsIgnoreCase(action);
	}
}
