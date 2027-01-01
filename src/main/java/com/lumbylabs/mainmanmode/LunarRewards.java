package com.lumbylabs.mainmanmode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InterfaceID.PmoonReward;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.WidgetUtil;

// Loot Tracker emits the roll when the screen opens. Settle the original
// journal entries on collection so a claim never counts as a second chest.
final class LunarRewards
{
	/** Group LOOT rows by chest reference so a partial claim excludes the whole roll from recovery. */
	static Map<Rebuild.Event, List<Rebuild.Event>> missed(List<Rebuild.Event> history, List<Rebuild.Event> pending)
	{
		Set<Rebuild.Event> outstanding = new HashSet<>(pending);
		Map<String, Rebuild.Event> rolls = new HashMap<>();
		Map<String, List<Rebuild.Event>> groups = new LinkedHashMap<>();
		for (int i = history.size() - 1; i >= 0; i--)
		{
			Rebuild.Event event = history.get(i);
			if (event.kind == Rebuild.Kind.START || event.kind == Rebuild.Kind.CLEAR)
			{
				break;
			}
			if (!Chest.MOONS.event.equalsIgnoreCase(event.note))
			{
				continue;
			}
			if (event.kind == Rebuild.Kind.GRIND_LOOT && event.reference.startsWith("chest/"))
			{
				rolls.put(event.reference.substring("chest/".length()), event);
			}
			else if (event.kind == Rebuild.Kind.LOOT)
			{
				String prefix = event.reference.substring(0, event.reference.lastIndexOf('/') + 1);
				groups.computeIfAbsent(prefix, key -> new ArrayList<>()).add(event);
			}
		}
		Map<Rebuild.Event, List<Rebuild.Event>> result = new LinkedHashMap<>();
		groups.forEach((prefix, drops) ->
		{
			Rebuild.Event first = drops.get(drops.size() - 1);
			if (!prefix.isEmpty() && first.reference.equals(prefix + "0") && outstanding.containsAll(drops))
			{
				Rebuild.Event roll = rolls.get(prefix);
				result.put(roll != null && roll.raw == 0 && roll.amount > 0 ? roll : first, drops);
			}
		});
		return result;
	}

	/**
	 * Prefer the journaled roll value. Otherwise estimate the stacks with available prices and reject
	 * overflow.
	 */
	static long value(Rebuild.Event roll, List<Rebuild.Event> drops, Map<Integer, Long> prices)
	{
		if (roll.kind == Rebuild.Kind.GRIND_LOOT)
		{
			return roll.amount;
		}
		long total = 0;
		for (Rebuild.Event drop : drops)
		{
			long price = drop.raw == ItemID.COINS ? 1 : prices.getOrDefault(drop.id, 0L);
			if (price > 0)
			{
				if (drop.amount > (Long.MAX_VALUE - total) / price)
				{
					return 0;
				}
				total += price * drop.amount;
			}
		}
		return total;
	}

	/** Record a confirmed adjustment and close the associated pending drops to prevent repeat recovery. */
	static void recover(Rebuild state, Rebuild.Event roll, List<Rebuild.Event> drops, Map<Integer, Long> prices)
	{
		long amount = value(roll, drops, prices);
		if (!state.wallet() || drops.isEmpty() || amount <= 0 || state.balance > Long.MAX_VALUE - amount
			|| drops.stream().anyMatch(drop -> state.pending.get(drop.reference) != drop))
		{
			return;
		}
		String note = roll.kind == Rebuild.Kind.LOOT ? "Recovered Lunar Chest (estimated)" : "Recovered Lunar Chest";
		state.apply(Rebuild.Event.action(Rebuild.Kind.ADJUST_GP, 0, amount, roll.reference, note));
		for (Rebuild.Event drop : drops)
		{
			state.apply(Rebuild.Event.action(Rebuild.Kind.DISMISS, drop.id, 0, drop.reference, drop.note));
		}
	}

	private final Map<Rebuild.Event, Long> preview = new LinkedHashMap<>();
	private int actionTick = -1;
	private int selected;
	private boolean bankAll;
	private boolean closed;

	/** Forget the chest preview and any pending claim when the reward context ends. */
	void reset()
	{
		preview.clear();
		bankAll = false;
		closed = false;
		actionTick = -1;
	}

	/** Store a previewed drop and its price until the player claims it. */
	void remember(Rebuild.Event drop, long price)
	{
		preview.put(drop, price);
	}

	/** Record the selected item or bulk action so later container changes can be attributed to the player. */
	void click(int component, String option, int item, int tick)
	{
		if (preview.isEmpty() || WidgetUtil.componentToInterface(component) != InterfaceID.PMOON_REWARD)
		{
			return;
		}
		String operation = option == null ? "" : Grinds.normalize(option);
		boolean confirming = bankAll && (component == PmoonReward.YES || component == PmoonReward.YES_TEMPLATE
			|| component == PmoonReward.YES_TEMPLATE_BG || component == PmoonReward.YES_TEXT);
		actionTick = -1;
		selected = 0;
		bankAll = false;
		closed = false;
		switch (component)
		{
			case PmoonReward.BANK_ALL:
			case PmoonReward.BANK_ALL_BG_1:
			case PmoonReward.BANK_ALL_GRAPHIC_1:
				bankAll = true;
				break;
			case PmoonReward.INV_ALL:
			case PmoonReward.INV_ALL_BG:
			case PmoonReward.INV_ALL_GRAPHIC:
				break;
			case PmoonReward.REWARD_INV:
				if (item <= 0 || !(operation.startsWith("take") || operation.startsWith("bank")
					|| operation.startsWith("withdraw")))
				{
					return;
				}
				selected = item;
				break;
			default:
				if (!confirming && !operation.equals("bank all") && !operation.equals("bank-all"))
				{
					return;
				}
				bankAll = true;
		}
		actionTick = tick;
	}

	/** Allow a Bank All fallback on close while giving real container updates priority. */
	void screenClosed()
	{
		closed = bankAll;
	}

	/** Finish a pending Bank All claim when closing the interface hid the last stack changes. */
	boolean settleClosed(Rebuild state, SessionProfit profit, int tick)
	{
		if (!closed || tick <= actionTick || tick - actionTick > 8)
		{
			return false;
		}
		int before = state.history.size();
		changed(state, profit, tick, id -> 0);
		return state.history.size() != before;
	}

	/** Check whether the item and tick fall within the current claim action. */
	boolean matches(Rebuild.Event drop, int tick)
	{
		return actionTick >= 0 && tick >= actionTick && tick - actionTick <= 8
			&& (selected == 0 || selected == drop.raw) && preview.containsKey(drop);
	}

	/** Reconcile remaining chest quantities and credit only the portion covered by the player's action. */
	void changed(Rebuild state, SessionProfit profit, int tick, IntUnaryOperator count)
	{
		bankAll = false;
		closed = false;
		preview.forEach((drop, price) ->
		{
			if (matches(drop, tick) && state.pending.containsKey(drop.reference))
			{
				long quantity = drop.amount - count.applyAsInt(drop.raw);
				if (quantity > 0)
				{
					state.collect(drop, quantity, price);
					profit.pickup(price, quantity);
				}
			}
		});
		preview.keySet().removeIf(drop -> !state.pending.containsKey(drop.reference));
	}
}
