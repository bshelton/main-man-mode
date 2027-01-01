package com.lumbylabs.mainmanmode;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(MainManModeConfig.GROUP)
public interface MainManModeConfig extends Config
{
	// Keep the original settings, sync keys and plugin data directory across the rename.
	String GROUP = "rebuild-mode";

	@ConfigItem(keyName = "overlay", name = "Grind overlay", description = "Show progress only while a grind is active")
	default boolean overlay()
	{
		return true;
	}

	@ConfigItem(keyName = "unlockNotifications", name = "Unlock notifications",
		description = "Briefly show new item permissions, including the item sprite and unlock source.")
	default boolean unlockNotifications()
	{
		return true;
	}

	@ConfigItem(keyName = "autoPickups", name = "Auto-confirm pickups",
		description = "Credit matched pickups, Thieving, clues, chest rewards and raid claims, including loot sent to the bank.")
	default boolean autoPickups()
	{
		return true;
	}

	@ConfigItem(keyName = "compact", name = "Compact overlay", description = "Show the active item, progress and kills per hour")
	default boolean compact()
	{
		return false;
	}

	@ConfigItem(keyName = "geRestriction", name = "GE buy restriction",
		description = "Choose which locked items to restrict. Eligible GP can fund gear purchases.")
	default GeRestriction geRestriction()
	{
		return GeRestriction.GEAR;
	}

	@ConfigItem(keyName = "bankMarks", name = "Bank gear markers", description = "Show permission icons and goal borders in your bank")
	default boolean bankMarks()
	{
		return true;
	}

	@ConfigItem(keyName = "inventoryMarks", name = "Inventory gear markers", description = "Mark gear in your inventory")
	default boolean inventoryMarks()
	{
		return true;
	}

	@ConfigItem(keyName = "equipmentMarks", name = "Equipment gear markers", description = "Mark worn gear in the equipment tab")
	default boolean equipmentMarks()
	{
		return true;
	}

	@ConfigItem(keyName = "warnLocked", name = "Warn on locked equipment", description = "Show a local game message when you equip locked gear")
	default boolean warnLocked()
	{
		return true;
	}

	@ConfigItem(keyName = "blockLocked", name = "Block locked gear",
		description = "Stop Wear, Wield and Equip clicks on locked gear during a run. You can still withdraw and deposit items.")
	default boolean blockLocked()
	{
		return false;
	}
}
