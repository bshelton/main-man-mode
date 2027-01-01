package com.lumbylabs.mainmanmode;

import java.util.List;
import java.util.Map;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;
import static org.junit.Assert.*;

public class JournalTextTest
{
	private final int helm = ItemID.BARROWS_AHRIM_HEAD;
	private final View view;

	public JournalTextTest()
	{
		Rebuild state = new Rebuild();
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		view = new View("Player", state, new LootSession(), Map.of(helm, "Ahrim's hood"), Map.of(),
			action -> action.accept(state), query -> {}, (source, query, callback) -> {}, ids -> {});
	}

	private String line(Rebuild.Kind kind, int id, int raw, long amount, String reference)
	{
		return JournalText.line(view, 2, new Rebuild.Event(1, kind, id, raw, amount, reference, "a • b"));
	}

	@Test
	public void walletUsesSignedPricesAndPickupQuantities()
	{
		assertTrue(line(GE_BUY, helm, helm, 50, "").contains("GE_BUY    -50 GP"));
		assertTrue(line(PICKUP_VALUE, helm, 3, 150, "").contains("Ahrim's hood × 3    +150 GP"));
		assertTrue(line(SUPPLY_COST, 0, 0, -10, "reclaim").contains("DEATH FEE    -10 GP"));
		assertTrue(line(ADJUST_GP, 0, 0, 50, "savings/test").contains("SAVINGS    +50 GP"));
	}

	@Test
	public void chestHistoryDistinguishesSelectionFromWinningPiece()
	{
		int key = Chest.BARROWS.key;
		assertTrue(line(CHEST_GOAL, key, 0, 5, "").contains("Barrows · 2 selected"));
		assertTrue(line(COMPLETE_GOAL, key, helm, 0, "").endsWith("Barrows · Ahrim's hood    a | b\n"));
		assertTrue(line(MANUAL_UNLOCK, helm, helm, 0, "chest").contains("CHEST REWARD"));
	}
}
