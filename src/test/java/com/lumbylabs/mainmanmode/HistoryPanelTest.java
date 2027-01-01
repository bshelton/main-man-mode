package com.lumbylabs.mainmanmode;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.Test;
import static com.lumbylabs.mainmanmode.DashboardTest.find;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;
import static net.runelite.api.gameval.ItemID.*;
import static org.junit.Assert.*;

public class HistoryPanelTest
{
	private final Rebuild state = new Rebuild();
	private final List<List<Integer>> requests = new ArrayList<>();

	private View snapshot(Map<Integer, AsyncBufferedImage> images)
	{
		return new View("Player", state, new LootSession(), Map.of(RUNE_FULL_HELM, "Rune full helm"),
			images, action -> {}, q -> {}, (s, q, c) -> {}, requests::add);
	}

	private List<JLabel> unlocks(HistoryPanel panel)
	{
		return find(panel, JLabel.class).stream().filter(l -> l.getToolTipText() != null)
			.collect(Collectors.toList());
	}

	@Test
	public void latestTenFollowGrantOrderEvenForTiedTimesAndRelocks() throws Exception
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		List<Integer> items = new ArrayList<>(Gear.STARTING_CATALOG);
		java.util.Collections.reverse(items);
		for (int id : items)
		{
			state.apply(new Rebuild.Event(1000, MANUAL_UNLOCK, id, id, 0, "", "Gear " + id));
		}
		state.apply(Rebuild.Event.action(REVOKE, items.get(5), 0, "", "Re-locked"));
		items.remove(5);
		state.observe(Rebuild.Event.action(LOOT, COINS, 20, "unclaimed", "Other"));
		SwingUtilities.invokeAndWait(() ->
		{
			HistoryPanel panel = new HistoryPanel();
			panel.showView(snapshot(Map.of()));
			List<JLabel> slots = unlocks(panel);
			assertEquals(10, slots.size());
			for (int i = 0; i < slots.size(); i++)
			{
				assertTrue(slots.get(i).getToolTipText().contains("Gear " + items.get(items.size() - 10 + i)));
			}
			assertFalse(find(panel, JLabel.class).stream().anyMatch(l -> l.getText().contains("Other")));
			find(panel, JTextField.class).get(0).setText("unmatched");
			assertEquals(10, unlocks(panel).size());
			TestFixtures.startRun(state, Rebuild.MODE, List.of(RUNE_FULL_HELM), 0);
			panel.showView(snapshot(Map.of()));
			assertTrue(unlocks(panel).isEmpty());
		});
	}

	@Test
	public void repeatedPickupsAndOrdinaryLootDoNotCreateOrReorderUnlocks() throws Exception
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		for (int id : List.of(RUNE_FULL_HELM, RUNE_PLATEBODY, RUNE_FULL_HELM, COINS))
		{
			Rebuild.Event drop = Rebuild.Event.action(LOOT, id, 1, "loot" + state.history.size(), "Chest");
			state.observe(drop);
			state.collect(drop, 1, 10);
		}
		SwingUtilities.invokeAndWait(() ->
		{
			HistoryPanel panel = new HistoryPanel();
			panel.showView(snapshot(Map.of()));
			List<JLabel> slots = unlocks(panel);
			assertEquals(2, slots.size());
			assertTrue(slots.get(0).getToolTipText().contains("Rune full helm"));
			assertTrue(slots.get(1).getToolTipText().contains("#" + RUNE_PLATEBODY));
			assertEquals(2, find(panel, JLabel.class).stream().filter(l -> "Rune full helm × 1".equals(l.getText())).count());
		});
	}

	@Test
	public void spritesArriveAfterFirstRenderAndAmountsKeepTheirSigns() throws Exception
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		Rebuild.Event drop = Rebuild.Event.action(LOOT, RUNE_FULL_HELM, 2, "reward", "Chest");
		state.observe(drop);
		state.collect(drop, 2, 1500);
		state.chargeSupplies(200);
		SwingUtilities.invokeAndWait(() ->
		{
			HistoryPanel panel = new HistoryPanel();
			panel.showView(snapshot(Map.of()));
			AsyncBufferedImage helm = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
			AsyncBufferedImage coins = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
			panel.showView(snapshot(Map.of(RUNE_FULL_HELM, helm, COINS, coins)));
			assertSame(helm, ((ImageIcon) unlocks(panel).get(0).getIcon()).getImage());
			List<JLabel> labels = find(panel, JLabel.class);
			assertTrue(labels.stream().anyMatch(l -> "+3,000 GP".equals(l.getText())));
			assertTrue(labels.stream().anyMatch(l -> "-200 GP".equals(l.getText())));
			assertTrue(labels.stream().anyMatch(l -> l.getIcon() instanceof ImageIcon
				&& ((ImageIcon) l.getIcon()).getImage() == coins));
			find(panel, JTextField.class).get(0).setText("PICKUP_VALUE");
			assertTrue(find(panel, JLabel.class).stream().anyMatch(l -> "Rune full helm × 2".equals(l.getText())));
			assertEquals(1, requests.size());
		});
	}
}
