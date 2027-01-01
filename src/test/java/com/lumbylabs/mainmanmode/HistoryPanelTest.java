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

	private List<JLabel> collections(HistoryPanel panel)
	{
		return find(panel, JLabel.class).stream().filter(l -> l.getToolTipText() != null)
			.collect(Collectors.toList());
	}

	@Test
	public void latestTenUseReceiptOrderAcrossTiesAndRepeatStacks() throws Exception
	{
		TestFixtures.startRun(state, Rebuild.MODE, List.of(), 0);
		for (int n = 1; n <= 12; n++)
		{
			String reference = "stack" + n;
			state.observe(Rebuild.Event.action(LOOT, RUNE_FULL_HELM, n, reference, "Chest"));
			state.apply(new Rebuild.Event(1000, PICKUP_VALUE, RUNE_FULL_HELM, n, 100L * n, reference, "Chest"));
		}
		state.observe(Rebuild.Event.action(LOOT, COINS, 20, "unclaimed", "Other"));
		SwingUtilities.invokeAndWait(() ->
		{
			HistoryPanel panel = new HistoryPanel();
			panel.showView(snapshot(Map.of()));
			List<JLabel> slots = collections(panel);
			assertEquals(10, slots.size());
			for (int i = 0; i < slots.size(); i++)
			{
				assertTrue(slots.get(i).getToolTipText().contains("Rune full helm × " + (i + 3) + " (#"));
			}
			assertEquals(List.of(List.of(RUNE_FULL_HELM, COINS)), requests);
			find(panel, JTextField.class).get(0).setText("unmatched");
			assertEquals(10, collections(panel).size());
			TestFixtures.startRun(state, Rebuild.MODE, List.of(RUNE_FULL_HELM), 0);
			panel.showView(snapshot(Map.of()));
			assertTrue(collections(panel).isEmpty());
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
			assertSame(helm, ((ImageIcon) collections(panel).get(0).getIcon()).getImage());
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
