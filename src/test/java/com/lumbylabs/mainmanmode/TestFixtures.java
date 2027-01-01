package com.lumbylabs.mainmanmode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Defaults for tests that exercise the real run, pickup and sync rules without a RuneLite client. */
final class TestFixtures
{
	private TestFixtures() {}

	/** Build the Swing components without opening a window or scanning the player's account. */
	static Dashboard dashboard()
	{
		return dashboard(ignored -> {}, ignored -> {});
	}

	/** Allow reward tests to observe scan requests while treating price lookups as unavailable. */
	static Dashboard dashboard(Consumer<View> quests, Consumer<View> diaries)
	{
		return new Dashboard(null, quests, diaries, (ids, callback) -> callback.accept(Map.of()));
	}

	/** Treat each supplied ID as a manually chosen starter with no bank or log evidence. */
	static void startRun(Rebuild state, String rule, List<Integer> starters, long allowance)
	{
		List<StartingItems.Choice> choices = new ArrayList<>();
		for (int id : starters)
		{
			choices.add(new StartingItems.Choice(id, "", StartingItems.Source.STARTER));
		}
		state.startRun(rule, choices, allowance);
	}

	/** Report an NPC drop before any pickup has been observed. */
	static boolean receiveNpcLoot(LootSession session, Rebuild state, int tick, long time,
		String source, List<LootSession.Stack> stacks)
	{
		return session.receive(state, tick, time, source, stacks, RewardSource.NPC, false);
	}

	/** Simulate a Take click on an unnoted item with an empty bone sack. */
	static void take(Possessions held, int id, int tick, boolean autoConfirm)
	{
		held.take(id, id, tick, autoConfirm, 0);
	}

	/** Compare saves without a previous conflict resolution. */
	static Rebuild selectSave(ProfileSync sync, Rebuild local, Map<String, String> copies)
	{
		return sync.select(local, copies, null);
	}
}
