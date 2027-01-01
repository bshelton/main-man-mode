package com.lumbylabs.mainmanmode;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;
import static net.runelite.api.gameval.ItemID.*;
import static org.junit.Assert.*;

public class WornGearTest
{
	private final Rebuild state = new Rebuild();

	private View view(Rebuild run)
	{
		return new View("Test", run, new LootSession(), Map.of(), Map.of(),
			action -> action.accept(run), query -> {}, (source, query, callback) -> {}, ids -> {});
	}

	private Rebuild reload(Rebuild run) throws Exception
	{
		StringWriter out = new StringWriter();
		ProfileStore.encode(out, "test", run.history);
		return ProfileStore.decode(new StringReader(out.toString()), "test");
	}

	@Test
	public void inventoryUnlockAndEquipmentRelockShareOnePermission()
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		Map<Integer, Integer> pieces = Map.of(
			GRACEFUL_HOOD_FREMENNIK_WORN, GRACEFUL_HOOD_FREMENNIK,
			GRACEFUL_CAPE_FREMENNIK_WORN, GRACEFUL_CAPE_FREMENNIK,
			GRACEFUL_TOP_FREMENNIK_WORN, GRACEFUL_TOP_FREMENNIK,
			GRACEFUL_LEGS_FREMENNIK_WORN, GRACEFUL_LEGS_FREMENNIK,
			GRACEFUL_GLOVES_FREMENNIK_WORN, GRACEFUL_GLOVES_FREMENNIK,
			GRACEFUL_BOOTS_FREMENNIK_WORN, GRACEFUL_BOOTS_FREMENNIK);
		pieces.forEach((worn, inventory) ->
		{
			assertEquals(inventory.intValue(), Gear.inventoryId(worn));
			ItemAction.UNLOCK.apply(state, inventory, "Graceful", "");
			assertTrue(state.unlocked(worn));
			assertTrue(view(state).unlocked(worn));
			assertTrue(ItemAction.options(view(state), worn).contains(ItemAction.LOCK));
			assertFalse(state.unlocked(GRACEFUL_CAPE));
			ItemAction.LOCK.apply(state, Gear.inventoryId(worn), "Graceful", "");
			assertFalse(view(state).unlocked(inventory));
		});
	}

	@Test
	public void legacyDoubleUnlockCountsOnceAndLaterRelockSurvivesReload() throws Exception
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		int before = state.catalog.size();
		for (int id : List.of(GRACEFUL_CAPE_FREMENNIK, GRACEFUL_CAPE_FREMENNIK_WORN))
		{
			state.apply(Rebuild.Event.action(TRACK, id, 0, "", "Graceful cape"));
			state.apply(Rebuild.Event.action(MANUAL_UNLOCK, id, 0, "", ""));
		}
		Rebuild copy = reload(state);
		assertEquals(before + 1, view(copy).catalog.size());
		assertEquals(state.history.size(), copy.history.size());
		assertTrue(copy.unlocked(GRACEFUL_CAPE_FREMENNIK));
		ItemAction.LOCK.apply(copy, GRACEFUL_CAPE_FREMENNIK, "Graceful cape", "");
		assertFalse(reload(copy).unlocked(GRACEFUL_CAPE_FREMENNIK_WORN));
	}

	@Test
	public void wornOnlyStarterSurvivesReloadAndCanBeRelocked() throws Exception
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(GRACEFUL_BOOTS_FREMENNIK_WORN), 0);
		Rebuild copy = reload(state);
		assertTrue(copy.unlocked(GRACEFUL_BOOTS_FREMENNIK));
		assertTrue(copy.catalog.contains(GRACEFUL_BOOTS_FREMENNIK));
		ItemAction.LOCK.apply(copy, GRACEFUL_BOOTS_FREMENNIK, "Graceful boots", "");
		assertFalse(reload(copy).unlocked(GRACEFUL_BOOTS_FREMENNIK_WORN));
	}
}
