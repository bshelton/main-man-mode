package com.lumbylabs.mainmanmode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import lombok.Value;

// Session-only evidence. Inventory changes alone never establish a pickup.
final class Possessions
{
	enum Location { INVENTORY, EQUIPMENT, BANK }

	@Value
	static class Snapshot
	{
		Map<Integer, Long> inventory;
		Map<Integer, Long> equipment;
		Map<Integer, Long> bank;

		/** Describe known quantities while distinguishing an unseen container from an empty one. */
		String describe(int id)
		{
			return "Inv " + count(inventory, id) + "   Worn " + count(equipment, id) + "   Bank " + count(bank, id);
		}

		/** Display a question mark for an unseen container and zero for a known empty slot. */
		private static String count(Map<Integer, Long> container, int id)
		{
			return container == null ? "?" : String.valueOf(container.getOrDefault(id, 0L));
		}
	}

	private Map<Integer, Long> inventory;
	private Map<Integer, Long> equipment;
	private Map<Integer, Long> bank;
	private Map<Integer, Long> rawInventory;
	private static final int MAX_AGE = 200;
	@Value
	private static class Candidate
	{
		int tick;
		long price;
	}

	private final Map<String, Candidate> observed = new LinkedHashMap<>();
	final CoinPouches pouches = new CoinPouches();
	final LunarRewards lunar = new LunarRewards();
	private int payout;
	final SessionProfit profit = new SessionProfit();
	private int equipmentTick = -1;
	private Map<Integer, Long> previousEquipment;
	private final Map<Integer, Integer> lastWarning = new HashMap<>();
	private Set<Integer> wornLocked = Set.of();
	@Value
	private static class Take
	{
		int canonical;
		int tick;
		boolean auto;
		int sackCount;
	}

	private final Map<Integer, Take> takes = new LinkedHashMap<>();

	/** Capture the last observed inventory, equipment and bank counts for display. */
	Snapshot snapshot()
	{
		return new Snapshot(inventory, equipment, bank);
	}

	/** Keep the drop time and unit price for later matching and expire old observations. */
	void candidate(Rebuild.Event event, int tick, long price)
	{
		Iterator<Candidate> times = observed.values().iterator();
		while (times.hasNext() && tick - times.next().tick > MAX_AGE)
		{
			times.remove();
		}
		observed.put(event.reference, new Candidate(tick, price));
	}

	// Reward widgets and inventory changes can arrive in either order.
	// Only match a direct deposit within one tick, never a bank or GE transfer.
	private Map<Integer, Long> beforeGain;
	private int gainTick;
	private final List<Rebuild.Event> chestDrops = new ArrayList<>();

	/** Return positive raw inventory changes from the requested tick for a direct chest claim. */
	Map<Integer, Integer> deposits(int tick)
	{
		Map<Integer, Integer> gains = new HashMap<>();
		if (beforeGain != null && gainTick == tick)
		{
			rawInventory.forEach((raw, count) ->
			{
				long gain = count - beforeGain.getOrDefault(raw, 0L);
				if (gain > 0)
				{
					gains.put(raw, Math.toIntExact(gain));
				}
			});
		}
		return gains;
	}

	/** Match an inventory update that arrived first or keep the drop for a later update. */
	void chestReward(Rebuild state, Rebuild.Event drop, int tick, long price)
	{
		if (!collectReward(state, drop, tick, price))
		{
			chestDrops.removeIf(d -> !observed.containsKey(d.reference) || tick - observed.get(d.reference).tick > 1);
			chestDrops.add(drop);
		}
	}

	/** Credit only the portion of a recent inventory gain still available to this reward. */
	private boolean collectReward(Rebuild state, Rebuild.Event drop, int tick, long price)
	{
		if (beforeGain == null || Math.abs(tick - gainTick) > 1 || !state.pending.containsKey(drop.reference))
		{
			return false;
		}
		long before = beforeGain.getOrDefault(drop.raw, 0L);
		long gain = rawInventory.getOrDefault(drop.raw, 0L) - before;
		if (gain <= 0)
		{
			return false;
		}
		long quantity = Math.min(drop.amount, gain);
		beforeGain.put(drop.raw, before + quantity);
		state.collect(drop, quantity, price);
		profit.pickup(price, quantity);
		observed.remove(drop.reference);
		return true;
	}

	/** Return the last observed pouch payout and consume it so a second read cannot pay again. */
	int claimCoins()
	{
		int coins = payout;
		payout = 0;
		return coins;
	}

	/** Forget temporary inventory evidence when container tracking restarts. */
	void resetInventory()
	{
		lunar.reset();
		pouches.reset();
		payout = 0;
		rawInventory = null;
		beforeGain = null;
		chestDrops.clear();
		takes.clear();
	}

	/** Remember a ground click by raw item ID, including the starting sack count for bone pickups. */
	void take(int raw, int canonical, int tick, boolean autoConfirm, int sackCount)
	{
		takes.values().removeIf(take -> tick - take.tick > 8);
		takes.put(raw, new Take(canonical, tick, autoConfirm, sackCount));
	}

	/** Consume the same Take evidence as the backpack so a sack gain cannot credit a pickup twice. */
	boolean sackChanged(IntUnaryOperator count, int tick, boolean transfer, Rebuild state)
	{
		if (transfer)
		{
			takes.clear();
			return false;
		}
		return matchTakes(state, tick, count, null);
	}

	/** Match each click to a quantity gain in the backpack or sack and expire stale clicks. */
	private boolean matchTakes(Rebuild state, int tick, IntUnaryOperator sack, Map<Integer, Long> backpack)
	{
		boolean changed = false;
		Iterator<Map.Entry<Integer, Take>> clicks = takes.entrySet().iterator();
		while (clicks.hasNext())
		{
			Map.Entry<Integer, Take> click = clicks.next();
			int raw = click.getKey();
			Take take = click.getValue();
			if (tick < take.tick || tick - take.tick > 8)
			{
				clicks.remove();
				continue;
			}
			long delta = sack != null ? sack.applyAsInt(raw) - take.sackCount
				: backpack.getOrDefault(raw, 0L) - rawInventory.getOrDefault(raw, 0L);
			if (delta > 0)
			{
				matchPickup(state, tick, delta, raw, take);
				if (backpack != null)
				{
					// A ground pickup cannot also be a direct chest deposit.
					rawInventory.put(raw, backpack.get(raw));
				}
				clicks.remove();
				changed = true;
			}
			else if (sack != null && delta < 0)
			{
				clicks.remove();
			}
		}
		return changed;
	}

	/**
	 * Replace one container snapshot and reconcile gains. Canonical counts determine ownership while raw
	 * counts distinguish the exact form picked up.
	 */
	boolean update(Location location, Map<Integer, Long> counts, Map<Integer, Long> raw, int tick,
		boolean transfer, Rebuild state)
	{
		Map<Integer, Long> next = Map.copyOf(counts);
		switch (location)
		{
			case BANK:
				beforeGain = null;
				chestDrops.clear();
				takes.clear();
				boolean bankChanged = !next.equals(bank);
				bank = next;
				return bankChanged;
			case EQUIPMENT:
				boolean wornChanged = !next.equals(equipment);
				previousEquipment = equipment;
				equipmentTick = tick;
				equipment = next;
				return wornChanged;
			case INVENTORY:
				boolean changed = !next.equals(inventory);
				beforeGain = null;
				if (transfer || rawInventory == null)
				{
					chestDrops.clear();
					takes.clear();
				}
				else if (state.dropOnly())
				{
					// Compare canonical quantities, so noting or moving worn gear
					// into the inventory does not count as a new acquisition.
					for (Map.Entry<Integer, Long> item : next.entrySet())
					{
						int id = item.getKey();
						if (item.getValue() > inventory.getOrDefault(id, 0L)
							&& (equipment == null || !equipment.containsKey(id))
							&& (previousEquipment == null || tick - equipmentTick > 1 || !previousEquipment.containsKey(id))
							&& takes.values().stream().noneMatch(take -> take.canonical == id && tick - take.tick <= 8))
						{
							state.acquired(id);
						}
					}
				}
				changed |= matchTakes(state, tick, null, raw);
				payout = pouches.payout(rawInventory, raw, tick, transfer);
				if (payout > 0)
				{
					rawInventory.put(net.runelite.api.gameval.ItemID.COINS, raw.get(net.runelite.api.gameval.ItemID.COINS));
				}
				if (!transfer && rawInventory != null)
				{
					gainTick = tick;
					beforeGain = rawInventory;
				}
				rawInventory = new HashMap<>(raw);
				chestDrops.removeIf(drop ->
				{
					Candidate match = observed.get(drop.reference);
					if (match != null && lunar.matches(drop, tick))
					{
						return collectReward(state, drop, tick, match.price);
					}
					return match == null || tick - match.tick > 1 || collectReward(state, drop, match.tick, match.price);
				});
				inventory = next;
				return changed;
			default:
				throw new IllegalArgumentException();
		}
	}

	/**
	 * Allocate the observed gain to the newest matching drops. If evidence is insufficient, only the Drop
	 * only acquisition rule can grant an unlock.
	 */
	private void matchPickup(Rebuild state, int tick, long delta, int takeId, Take take)
	{
		if (!take.auto && !state.dropOnly())
		{
			return;
		}
		List<Rebuild.Event> matches = new ArrayList<>();
		long available = 0;
		for (Map.Entry<String, Candidate> entry : observed.entrySet())
		{
			Rebuild.Event drop = state.pending.get(entry.getKey());
			Candidate candidate = entry.getValue();
			if (drop == null || drop.raw != takeId || candidate.tick > take.tick || tick - candidate.tick > MAX_AGE)
			{
				continue;
			}
			matches.add(drop);
			available += drop.amount;
		}
		if (available < delta)
		{
			state.acquired(take.canonical);
			return;
		}
		for (int i = matches.size() - 1; i >= 0 && delta > 0; i--)
		{
			Rebuild.Event drop = matches.get(i);
			long quantity = Math.min(drop.amount, delta);
			long price = observed.remove(drop.reference).price;
			state.collect(drop, quantity, price);
			profit.pickup(price, quantity);
			delta -= quantity;
		}
	}

	/** Return newly worn locked items, suppressing repeat warnings for the same item within 15 ticks. */
	Set<Integer> warnings(Set<Integer> locked, int tick)
	{
		Set<Integer> result = new HashSet<>();
		for (int id : locked)
		{
			if (!wornLocked.contains(id) && (!lastWarning.containsKey(id) || tick - lastWarning.get(id) >= 15))
			{
				result.add(id);
				lastWarning.put(id, tick);
			}
		}
		wornLocked = Set.copyOf(locked);
		return result;
	}
}
