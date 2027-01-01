package com.lumbylabs.mainmanmode;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
final class Reward
{
	final int id;
	final Rebuild.Kind kind;
	final int reference;
	final String label;

	/** Record a reviewed reward only if the run is active and no earlier permission decision exists. */
	void grant(Rebuild state)
	{
		if (state.run > 0 && !state.permissions.containsKey(id))
		{
			state.apply(Rebuild.Event.action(kind, id, 0, Integer.toString(reference), label));
		}
	}
}
