package com.lumbylabs.mainmanmode;

import lombok.Value;

// Remaining quantities exist only for replay of historical sales.
@Value
final class LootLot
{
	Rebuild.Event drop;
	long confirmed;
	long remaining;
	long creditedGp; // -1 for old or Drop only pickups

	/** Return a lot with fewer units eligible for historical sale replay, preserving the original credit. */
	LootLot remove(long quantity)
	{
		Rebuild.require(quantity > 0 && quantity <= remaining);
		return new LootLot(drop, confirmed, remaining - quantity, creditedGp);
	}
}
