package com.lumbylabs.mainmanmode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Value;
import net.runelite.client.util.Text;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;
import static com.lumbylabs.mainmanmode.Rebuild.require;

final class Grinds
{
	static final String NPC_LOOT_PREFIX = "npc/";
	private static final Pattern KILL = Pattern.compile("^Your (.{1,80}?) kill count is: *([0-9,]+)[.]?$", Pattern.CASE_INSENSITIVE);
	private static final Pattern COLOR = Pattern.compile("@[^@ ]+@");
	private static final Pattern NUMBER = Pattern.compile("[0-9]+|[0-9]{1,3}(,[0-9]{3})+");
	private static final Pattern SPACE = Pattern.compile("\\s+");

	/** Strip chat markup and normalize whitespace and case so loot and kill messages share a source key. */
	static String normalize(String name)
	{
		return SPACE.matcher(Text.removeTags(name).replace('\u00a0', ' ').trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
	}

	@Value
	static class Stats
	{
		static final Stats ZERO = new Stats(0, 0, 0, 0);
		long kills;
		long drops;
		long value;
		long unknown;

		/** Combine kill, drop and value totals using checked arithmetic. */
		Stats add(Stats other)
		{
			return new Stats(kills + other.kills, drops + other.drops,
				Math.addExact(value, other.value), unknown + other.unknown);
		}

		/** Subtract a session baseline from lifetime totals. */
		Stats since(Stats before)
		{
			return new Stats(kills - before.kills, drops - before.drops, value - before.value, unknown - before.unknown);
		}

		/** Format the kill count for a goal card. */
		String kc()
		{
			return String.format("%,d", kills);
		}

		/** Format the known drop value and flag any missing prices. */
		String estimate()
		{
			return String.format("%,d", value) + (unknown > 0 ? " + unknown" : "");
		}
	}

	@Value
	static class Goal
	{
		int id;
		long choices;
		int winner;
		int key;
		long created;
		long started;
		long ticks;
		String source;
		long target;
		int rate;
		boolean auto;
		boolean completed;
		long closingBalance;
		Stats total;
		Stats session;
		long sessionTicks;
		Set<String> monsters;

		/** Prefer the winning reward for completed chest goals and a selected piece otherwise. */
		int sprite()
		{
			return winner != 0 ? winner : Chest.sprite(id, choices);
		}

		/** Check whether the offline drop table supports kill counts for the selected source. */
		boolean tracksKc()
		{
			return source.isEmpty() ? !monsters.isEmpty() : monsters.contains(source);
		}

		/** Estimate the chance of at least one success over the observed kills using the configured rate. */
		String probability()
		{
			if (source.isEmpty() || total.kills == 0 || rate <= 0)
			{
				return "";
			}
			double chance = -Math.expm1(total.kills * Math.log1p(-1d / rate));
			return String.format(Locale.ROOT, "%.2f%%", chance * 100);
		}

		/** Describe the selected chest pieces or the goal's kill or GP target. */
		String targetText()
		{
			if (choices != 0)
			{
				return Long.bitCount(choices) == 1 ? "1 piece" : "Any of " + Long.bitCount(choices);
			}
			return target > 0 ? String.format("%,d KC", target)
				: target < 0 ? String.format("%,d GP", -target) : "Item goal";
		}

		/** Use kills for count goals and freeze GP progress at the closing balance when a goal finishes. */
		long progress(long balance)
		{
			return target < 0 ? (completed ? closingBalance : balance) : total.kills;
		}
	}

	// Chat and loot can arrive in either order. Consume each observation once,
	// using journal timestamps so replay produces the same count.
	private static final class KillPairs
	{
		private static final long WINDOW_MS = 5_000;
		private final ArrayDeque<Long> chat = new ArrayDeque<>();
		private final ArrayDeque<Long> loot = new ArrayDeque<>();

		/**
		 * Pair a chat message with a loot observation in either order. Return one only for a newly counted
		 * kill.
		 */
		int observe(long time, boolean fromChat)
		{
			expire(chat, time);
			expire(loot, time);
			if ((fromChat ? loot : chat).pollFirst() != null)
			{
				return 0;
			}
			(fromChat ? chat : loot).addLast(time);
			return 1;
		}

		/** Discard observations that have aged out of the pairing window. */
		private static void expire(ArrayDeque<Long> times, long time)
		{
			while (!times.isEmpty() && (time < times.peekFirst() || time - times.peekFirst() > WINDOW_MS))
			{
				times.removeFirst();
			}
		}
	}

	private static final class Entry
	{
		long choices;
		int winner;
		final int key;
		final long created;
		final Set<String> monsters;
		long started;
		long ticks;
		long initialTicks;
		String source = "";
		long target;
		int rate;
		boolean auto;
		boolean completed;
		long closingBalance;
		final Map<String, Stats> totals = new HashMap<>();
		final Map<String, Stats> before = new HashMap<>();

		Entry(int key, long created, Set<String> monsters)
		{
			this.key = key;
			this.created = created;
			this.monsters = monsters;
		}

		/** Capture lifetime and session totals for the selected source without exposing mutable counters. */
		Goal snapshot(int id)
		{
			Stats all = totals.getOrDefault(source, Stats.ZERO);
			return new Goal(id, choices, winner, key, created, started, ticks, source, target, rate, auto, completed, closingBalance,
				all, all.since(before.getOrDefault(source, Stats.ZERO)), ticks - initialTicks, monsters);
		}

		/** Remember elapsed ticks and source totals so a session reset preserves lifetime progress. */
		void baseline()
		{
			initialTicks = ticks;
			before.clear();
			before.putAll(totals);
		}

		/** Update the named source and overall totals. Treat an overflowing price as an unknown value. */
		void record(String name, Stats change)
		{
			for (String bucket : List.of("", name))
			{
				Stats old = totals.getOrDefault(bucket, Stats.ZERO);
				try
				{
					totals.put(bucket, old.add(change));
				}
				catch (ArithmeticException overflow)
				{
					totals.put(bucket, old.add(new Stats(change.kills, change.drops, 0, 1)));
				}
			}
		}
	}

	private final Map<Integer, Entry> entries = new HashMap<>();
	private final List<Goal> completed = new ArrayList<>();
	private final Map<String, Long> lastCount = new HashMap<>();
	private final Set<String> lootRefs = new HashSet<>();
	private final Map<String, KillPairs> pairs = new HashMap<>();

	/** Restart session counters for every live goal without changing the journal. */
	void newSession()
	{
		for (Entry entry : entries.values())
		{
			entry.baseline();
		}
	}

	/** Return queued goals in priority order followed by completed goals. */
	List<Goal> snapshot(Rebuild state)
	{
		List<Goal> result = new ArrayList<>();
		state.goals.forEach(id -> result.add(entries.get(id).snapshot(id)));
		result.addAll(completed);
		return List.copyOf(result);
	}

	/** Parse a supported kill-count message and record it only when it advances the known count. */
	boolean message(Rebuild state, String message)
	{
		if (state.run == 0 || message == null)
		{
			return false;
		}
		Matcher matcher = KILL.matcher(COLOR.matcher(normalize(message)).replaceAll(""));
		if (!matcher.matches() || !NUMBER.matcher(matcher.group(2)).matches())
		{
			return false;
		}
		String source = matcher.group(1);
		long count;
		try
		{
			count = Long.parseLong(matcher.group(2).replace(",", ""));
		}
		catch (NumberFormatException ex)
		{
			return false;
		}
		if (count <= lastCount.getOrDefault(source, 0L))
		{
			return false;
		}
		state.apply(Rebuild.Event.action(BOSS_KC, state.grind, count, source, source));
		return true;
	}

	/** Encode the rate, signed target, completion mode and normalized source into one goal event. */
	static Rebuild.Event settings(int id, String source, long target, int rate, boolean auto)
	{
		return new Rebuild.Event(System.currentTimeMillis(), GOAL_SETTINGS, id, rate, target,
			auto ? "auto" : "manual", normalize(source));
	}

	/** Reject edits from a stale goal card if the goal was completed or replaced. */
	void change(Rebuild state, Goal snapshot, Rebuild.Event event)
	{
		Entry current = entries.get(event.id);
		require(current != null && current.key == snapshot.key && !current.completed);
		state.apply(event);
	}

	/** Replay a goal event against the queue, current grind and accumulated statistics. */
	void apply(Rebuild s, Rebuild.Event e)
	{
		Entry entry = entries.get(e.id);
		switch (e.kind)
		{
			case CHEST_GOAL:
				Chest pool = Chest.goal(e.id);
				require(pool != null && e.amount > 0 && e.amount < (1L << pool.rewards.size()) && s.goals.add(e.id));
				entry = new Entry(s.history.size(), e.time, Set.of(normalize(pool.event)));
				entry.choices = e.amount;
				entry.source = normalize(pool.event);
				entries.put(e.id, entry);
				break;
			case GOAL:
				require(s.catalog.contains(Gear.inventoryId(e.id)) && s.goals.add(e.id));
				entries.put(e.id, new Entry(s.history.size(), e.time, s.dropSources.monsters(e.id)));
				break;
			case GRIND:
				require(s.goals.contains(e.id));
				if (s.grind != e.id)
				{
					pairs.clear();
				}
				s.grind = e.id;
				if (entry.started == 0)
				{
					entry.started = e.time;
				}
				break;
			case PAUSE:
				require(s.grind == e.id && entry != null);
				s.grind = 0;
				break;
			case COMPLETE_GOAL:
			case REMOVE_GOAL:
				require(s.goals.remove(e.id));
				entry.completed = e.kind == COMPLETE_GOAL;
				if (entry.completed)
				{
					if (entry.choices != 0 && e.raw > 0)
					{
						require(Chest.goal(e.id).selected(entry.choices, e.raw));
						entry.winner = e.raw;
					}
					entry.closingBalance = s.availableGp();
					completed.add(0, entry.snapshot(e.id));
				}
				entries.remove(e.id);
				if (s.grind == e.id)
				{
					s.grind = 0;
				}
				break;
			case PRIORITIZE:
				require(s.goals.contains(e.id));
				List<Integer> order = new ArrayList<>(s.goals);
				s.goals.clear();
				s.goals.add(e.id);
				s.goals.addAll(order);
				break;
			case GOAL_SETTINGS:
				require(s.catalog.contains(Gear.inventoryId(e.id)) && s.goals.contains(e.id) && e.note.length() <= 80 && e.amount != Long.MIN_VALUE
					&& e.raw >= 0 && (e.raw == 0 || !e.note.isBlank())
					&& ("manual".equals(e.reference) || "auto".equals(e.reference)));
				entry.source = e.note;
				entry.target = e.amount;
				entry.rate = e.raw;
				entry.auto = "auto".equals(e.reference);
				break;
			case BOSS_KC:
				require(s.grind == e.id && !e.reference.isBlank() && e.amount > lastCount.getOrDefault(e.reference, 0L));
				lastCount.put(e.reference, e.amount);
				if (entry != null && entry.choices == 0 && entry.monsters.contains(e.reference))
				{
					int kills = pairs.computeIfAbsent(e.reference, k -> new KillPairs()).observe(e.time, true);
					entry.record(e.reference, new Stats(kills, 0, 0, 0));
				}
				break;
			case GRIND_LOOT:
				require(entry != null && s.grind == e.id && e.amount >= 0 && (e.raw == 0 || e.raw == 1) && !e.note.isBlank()
					&& !e.reference.isBlank() && lootRefs.add(e.reference));
				if (entry.choices != 0)
				{
					require(entry.source.equals(e.note) && e.reference.startsWith("chest/"));
					entry.record(e.note, new Stats(1, 1, e.amount, e.raw));
					break;
				}
				// Preserve the original chat-only counts of older journals.
				int kills = e.reference.startsWith(NPC_LOOT_PREFIX) && entry.monsters.contains(e.note)
					? pairs.computeIfAbsent(e.note, k -> new KillPairs()).observe(e.time, false) : 0;
				entry.record(e.note, new Stats(kills, 1, e.amount, e.raw));
				break;
			case RESET_GRIND_SESSION:
				require(s.goals.contains(e.id));
				if (s.grind == e.id)
				{
					pairs.clear();
				}
				entry.baseline();
				break;
			case ACTIVE_TICKS:
				require(entry != null && s.grind == e.id && e.amount > 0);
				entry.ticks = Math.addExact(entry.ticks, e.amount);
				break;
			default:
				throw new IllegalArgumentException();
		}
	}

	/** Pick the image for the active item or a selected piece of its chest goal. */
	int activeSprite(int key)
	{
		return Chest.sprite(key, entries.get(key).choices);
	}

	/** Check the current goal's selection mask before accepting a chest reward. */
	boolean wanted(int key, int id)
	{
		return Chest.goal(key).selected(entries.get(key).choices, id);
	}

	/** Require an active queue entry with automatic completion enabled and an unlocked item. */
	boolean shouldComplete(Rebuild state, int id)
	{
		Entry entry = entries.get(id);
		return state.goals.contains(id) && entry.auto && state.unlocked(id);
	}
}
