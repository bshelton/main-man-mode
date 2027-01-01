package com.lumbylabs.mainmanmode;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class MainManModeLauncher
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(MainManModePlugin.class);
		RuneLite.main(args);
	}
}