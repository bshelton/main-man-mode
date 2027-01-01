package com.lumbylabs.mainmanmode;

import java.util.List;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;
import static net.runelite.api.GrandExchangeOfferState.*;
import static org.junit.Assert.*;

public class OfferTrackerTest
{
	private static final int ITEM = ItemID.ADAMANT_FULL_HELM;

	private static GrandExchangeOffer offer(GrandExchangeOfferState state)
	{
		return new GrandExchangeOffer()
		{
			public GrandExchangeOfferState getState() { return state; }
			public int getItemId() { return ITEM; }
			public int getTotalQuantity() { return 1; }
			public long getPrice() { return 50; }
			public int getQuantitySold() { return state == BOUGHT ? 1 : 0; }
			public long getSpent() { return state == BOUGHT ? 45 : 0; }
		};
	}

	private final GrandExchangeOffer[] slots = {offer(EMPTY)};
	private final Rebuild state = new Rebuild();
	private final OfferTracker tracker = new OfferTracker(() -> slots, id -> id, () -> {});

	@Test
	public void baselineAndDelayedConfirmationProtectTheBudget()
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 100);
		assertFalse(tracker.tick(state, 1));
		assertFalse(tracker.tick(state, 2));
		assertFalse(tracker.changed(state, 0, slots[0]));
		assertFalse(tracker.reserve(state, 0, ITEM, ITEM, 1, 50, 2));
		assertTrue(tracker.tick(state, 3));
		assertTrue(tracker.reserve(state, 0, ITEM, ITEM, 1, 50, 3));
		assertEquals(50, state.availableGp());
		assertFalse(tracker.tick(state, 12));
		assertEquals(50, state.availableGp());
		assertTrue(tracker.tick(state, 13));
		assertEquals(100, state.availableGp());
		assertFalse(state.unlocked(ITEM));
	}

	@Test
	public void missedOfferEventIsRecoveredOnceAndResetRequiresNewBaseline()
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 100);
		for (int tick = 1; tick <= 3; tick++)
		{
			tracker.tick(state, tick);
		}
		assertTrue(tracker.reserve(state, 0, ITEM, ITEM, 1, 50, 4));
		slots[0] = offer(BOUGHT);
		assertTrue(tracker.tick(state, 14));
		assertTrue(state.unlocked(ITEM));
		assertFalse(tracker.changed(state, 0, slots[0]));
		assertEquals(55, state.availableGp());
		tracker.reset();
		assertFalse(tracker.changed(state, 0, offer(EMPTY)));
	}
}
