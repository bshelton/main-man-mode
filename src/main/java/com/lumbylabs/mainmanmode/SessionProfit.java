package com.lumbylabs.mainmanmode;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToLongFunction;
import lombok.Value;

// Session totals reset on login. Reclaim fees post separately from batched supplies.
final class SessionProfit
{
	enum Cost { FOOD, DRINK, AMMO, RUNES }

	@Value
	static class Snapshot
	{
		long picked;
		long food;
		long drink;
		long ammo;
		long runes;
		long reclaims;
		boolean missingLoot;
		boolean missingCost;

		/** Total tracked supplies and reclaim fees for the displayed session. */
		long costs()
		{
			return food + drink + ammo + runes + reclaims;
		}

		/** Subtract recorded expenses from the value of collected loot. */
		long net()
		{
			return picked - costs();
		}

		/** Format collected value and flag any unpriced pickups. */
		String pickedText()
		{
			return String.format("%,d", picked) + (missingLoot ? " + unknown" : "");
		}
	}

	@Value
	private static class Use
	{
		Cost category;
		long price;
		int tick;
	}

	private long picked;
	private long spent;
	private long posted;
	private long reclaims;
	private final long[] costs = new long[Cost.values().length];
	private boolean missingLoot;
	private boolean missingCost;
	private final Map<Integer, Use> clicks = new HashMap<>();
	private Map<Integer, Long> previous;
	private int previousAmmo;
	private Snapshot snapshot;

	/** Reuse the session breakdown until a pickup, expense or fee changes it. */
	Snapshot snapshot()
	{
		if (snapshot == null)
		{
			snapshot = new Snapshot(picked, costs[Cost.FOOD.ordinal()], costs[Cost.DRINK.ordinal()],
				costs[Cost.AMMO.ordinal()], costs[Cost.RUNES.ordinal()], reclaims, missingLoot, missingCost);
		}
		return snapshot;
	}

	/** Add the value of a confirmed quantity and flag missing prices or overflow. */
	void pickup(long price, long quantity)
	{
		if (price <= 0 || quantity <= 0 || quantity > (Long.MAX_VALUE - picked) / price)
		{
			missingLoot = true;
		}
		else
		{
			picked += price * quantity;
		}
		snapshot = null;
	}

	/** Accumulate costs by category without allowing an invalid price to wrap the total. */
	private void spend(Cost category, long price, long quantity)
	{
		if (price <= 0 || quantity > (Long.MAX_VALUE - spent) / price)
		{
			missingCost = true;
		}
		else
		{
			costs[category.ordinal()] += price * quantity;
			spent += price * quantity;
		}
		snapshot = null;
	}

	/** Apply a confirmed PvM fee to both the wallet and the session breakdown. */
	boolean reclaim(Rebuild state, long gp)
	{
		if (gp <= 0 || !state.wallet())
		{
			return false;
		}
		state.chargeReclaim(gp);
		reclaims = Math.addExact(reclaims, gp);
		snapshot = null;
		return true;
	}

	/** Post only supply spending accumulated since the previous wallet debit. */
	boolean postCosts(Rebuild state, Snapshot before)
	{
		Snapshot after = snapshot();
		if (after == before)
		{
			return false;
		}
		if (state.wallet() && spent > posted)
		{
			state.chargeSupplies(spent - posted);
			posted = spent;
		}
		return true;
	}

	/** Save a food or drink action until a matching item loss confirms consumption. */
	void click(int id, Cost category, long price, int tick)
	{
		clicks.values().removeIf(use -> tick - use.tick > 4);
		clicks.put(id, new Use(category, price, tick));
	}

	/**
	 * Compare combined holdings once per tick. Transfers and deaths establish a new baseline without
	 * charging a loss.
	 */
	void observe(Map<Integer, Long> held, int ammo, Set<Integer> runes, int tick,
		boolean fighting, boolean transfer, IntToLongFunction price)
	{
		if (transfer || previous == null)
		{
			clicks.clear();
		}
		else
		{
			clicks.entrySet().removeIf(entry ->
			{
				Use use = entry.getValue();
				if (tick < use.tick || tick - use.tick > 4)
				{
					return true;
				}
				if (loss(held, entry.getKey()) <= 0)
				{
					return false;
				}
				spend(use.category, use.price, 1);
				return true;
			});
			if (fighting)
			{
				// Skip stack removals and gear swaps. Only small combat losses qualify.
				if (previousAmmo > 0 && (ammo == previousAmmo || ammo == 0))
				{
					long used = loss(held, previousAmmo);
					if (used > 0 && used <= 2)
					{
						spend(Cost.AMMO, price.applyAsLong(previousAmmo), used);
					}
				}
				for (int id : runes)
				{
					long used = loss(held, id);
					if (used > 0 && used <= 20)
					{
						spend(Cost.RUNES, price.applyAsLong(id), used);
					}
				}
			}
		}
		previous = held;
		previousAmmo = ammo;
	}

	/** Measure a decrease in the held quantity of a single item. */
	private long loss(Map<Integer, Long> held, int id)
	{
		return previous.getOrDefault(id, 0L) - held.getOrDefault(id, 0L);
	}
}
