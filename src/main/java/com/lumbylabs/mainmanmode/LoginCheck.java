package com.lumbylabs.mainmanmode;

import net.runelite.api.GameState;

// RuneLite can announce LOGGED_IN before either the RS profile or player is available.
enum LoginCheck
{
	SIGNED_OUT, WAITING, LOAD, PUBLISH, NONE;

	/**
	 * Decide whether the profile needs a read, a first display or more login information. Repeated ticks
	 * must not queue a second read.
	 */
	static LoginCheck next(GameState game, String key, String playerName, String requestedKey,
		boolean loaded, boolean displayed)
	{
		if (game == GameState.LOADING)
		{
			return NONE;
		}
		if (game != GameState.LOGGED_IN)
		{
			return SIGNED_OUT;
		}
		if (key == null || playerName == null || playerName.isBlank())
		{
			return WAITING;
		}
		if (!key.equals(requestedKey))
		{
			return LOAD;
		}
		return loaded && !displayed ? PUBLISH : NONE;
	}
}
