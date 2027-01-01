package com.lumbylabs.mainmanmode;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;

/** Tracks RuneLite offer timing on the client thread. Exchange owns the journal and GP rules. */
final class OfferTracker
{
	private static final int BASELINE_TICKS = 3;
	private static final int CONFIRMATION_TICKS = 10;
	private final Supplier<GrandExchangeOffer[]> readOffers;
	private final IntUnaryOperator canonicalize;
	private final Runnable flushTicks;
	private final Map<Integer, Integer> deadlines = new HashMap<>();
	private int baselineTicks = BASELINE_TICKS;

	/** Read slots lazily so ordinary ticks do not request an offer array from RuneLite. */
	OfferTracker(Supplier<GrandExchangeOffer[]> readOffers, IntUnaryOperator canonicalize, Runnable flushTicks)
	{
		this.readOffers = readOffers;
		this.canonicalize = canonicalize;
		this.flushTicks = flushTicks;
	}

	/** Forget pending clicks when the account or run changes. Existing slots need a fresh baseline. */
	void reset()
	{
		deadlines.clear();
		baselineTicks = BASELINE_TICKS;
	}

	/** Reserve GP only after the initial slot scan. Schedule a recheck in case no offer event arrives. */
	boolean reserve(Rebuild state, int slot, int raw, int id, int quantity, long price, int tick)
	{
		if (baselineTicks > 0 || !state.exchange.reserve(state, slot, raw, id, quantity, price))
		{
			return false;
		}
		deadlines.put(slot, tick + CONFIRMATION_TICKS);
		return true;
	}

	/** Wait for login offers to settle, then poll overdue confirmations. Return true if a save is needed. */
	boolean tick(Rebuild state, int tick)
	{
		int before = state.history.size();
		if (state.wallet() && baselineTicks > 0 && --baselineTicks == 0)
		{
			GrandExchangeOffer[] offers = readOffers.get();
			for (int slot = 0; slot < offers.length; slot++)
			{
				observe(state, slot, offers[slot], true);
			}
		}
		if (!deadlines.isEmpty())
		{
			deadlines.entrySet().removeIf(entry -> confirmed(state, entry.getKey(), tick, entry.getValue()));
		}
		return before != state.history.size();
	}

	/** Re-read the slot after an interrupted confirmation. A timeout alone cannot release a hold. */
	private boolean confirmed(Rebuild state, int slot, int tick, int deadline)
	{
		if (state.exchange.awaiting(slot) && tick >= deadline)
		{
			GrandExchangeOffer[] offers = readOffers.get();
			if (slot < offers.length)
			{
				observe(state, slot, offers[slot], false);
			}
		}
		return !state.exchange.awaiting(slot);
	}

	/** Ignore changes during the initial scan and report whether a live update changed the journal. */
	boolean changed(Rebuild state, int slot, GrandExchangeOffer offer)
	{
		if (!state.wallet() || baselineTicks > 0)
		{
			return false;
		}
		int before = state.history.size();
		observe(state, slot, offer, false);
		return before != state.history.size();
	}

	/** Pass buys and empty slots to Exchange. Record elapsed grind time before a fill can finish a goal. */
	private void observe(Rebuild state, int slot, GrandExchangeOffer offer, boolean baseline)
	{
		if (offer == null || slot < 0)
		{
			return;
		}
		Exchange.Snapshot snapshot = Exchange.Snapshot.read(slot, offer);
		if (!snapshot.buy() && snapshot.getState() != GrandExchangeOfferState.EMPTY)
		{
			return;
		}
		int raw = snapshot.getId();
		int id = raw == 0 ? 0 : canonicalize.applyAsInt(raw);
		if (snapshot.getState() == GrandExchangeOfferState.EMPTY || id > 0)
		{
			if (state.grind != 0 && snapshot.buy() && snapshot.getFilled() > 0)
			{
				flushTicks.run();
			}
			state.exchange.observe(state, snapshot, id, baseline);
		}
	}
}
