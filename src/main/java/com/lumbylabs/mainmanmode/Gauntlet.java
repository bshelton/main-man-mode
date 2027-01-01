package com.lumbylabs.mainmanmode;

import net.runelite.api.gameval.ObjectID;
import static net.runelite.api.gameval.ItemID.*;

final class Gauntlet
{
	private static final String NORMAL = "The Gauntlet";
	private static final String CORRUPTED = "The Corrupted Gauntlet";
	private String chest;
	private int clicked;
	private int claimed = -1;

	/** Check whether a chest interaction still awaits reward evidence. */
	boolean watching()
	{
		return chest != null;
	}

	/** Stop watching the chest after the reward has been recorded. */
	void recorded()
	{
		chest = null;
	}

	/** Identify instance-only items that must never become permanent rebuild unlocks. */
	static boolean temporary(int id)
	{
		// The permanent crystalline cape sits between the two sets of instance items.
		return (id >= GAUNTLET_SCEPTRE_HM && id <= GAUNTLET_TELEPORT_CRYSTAL_HM)
			|| (id >= GAUNTLET_SCEPTRE && id <= GAUNTLET_TELEPORT_CRYSTAL)
			|| (id >= GAUNTLET_COMBO_FOOD_HM && id <= GAUNTLET_ESCAPE_CRYSTAL)
			|| id == GAUNTLET_HM_HARPOON_FISHING || id == ECHO_GAUNTLET_CRYSTAL_DAGGER_T3;
	}

	/** Recognize the supported normal and corrupted reward names reported by Loot Tracker. */
	static boolean reward(String name)
	{
		return NORMAL.equals(name) || CORRUPTED.equals(name) || "Gauntlet".equals(name)
			|| "Corrupted Gauntlet".equals(name) || "Crystalline Hunllef".equals(name)
			|| "Corrupted Hunllef".equals(name);
	}

	/** Remember which chest the player approached and restart the claim window. */
	void click(int object, int tick)
	{
		switch (object)
		{
			case ObjectID.GAUNTLET_CHEST:
			case ObjectID.GAUNTLET_CHEST_CLOSED:
				chest = NORMAL;
				break;
			case ObjectID.GAUNTLET_CHEST_HM:
			case ObjectID.GAUNTLET_CHEST_CLOSED_HM:
				chest = CORRUPTED;
				break;
			default:
				return;
		}
		clicked = tick;
		claimed = -1;
	}

	/** Wait for the reward flag to clear and allow one more tick for the inventory update. */
	String claim(int tick, boolean available)
	{
		if (tick < clicked || tick - clicked > 12 || (claimed >= 0 && tick - claimed > 1))
		{
			chest = null;
		}
		if (chest == null || available)
		{
			return null;
		}
		if (claimed < 0)
		{
			claimed = tick;
		}
		return chest;
	}
}
