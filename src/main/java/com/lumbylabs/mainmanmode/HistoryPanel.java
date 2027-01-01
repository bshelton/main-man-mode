package com.lumbylabs.mainmanmode;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import net.runelite.api.gameval.ItemID;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;
import static com.lumbylabs.mainmanmode.RunSetup.BASE;
import static com.lumbylabs.mainmanmode.RunSetup.GOLD;
import static com.lumbylabs.mainmanmode.RunSetup.MINT;
import static com.lumbylabs.mainmanmode.RunSetup.MUTED;
import static com.lumbylabs.mainmanmode.RunSetup.SURFACE;
import static com.lumbylabs.mainmanmode.RunSetup.label;

/** Searchable journal with a separate strip of unlocks from the active run. */
final class HistoryPanel extends JPanel
{
	private static final int PAGE_SIZE = 100;
	private static final int SLOTS = 10;
	private static final Color ALTERNATE = new Color(32, 35, 41);
	private static final Color LOSS = new Color(255, 151, 135);
	private final JTextField search = new JTextField(18);
	private final JLabel count = new JLabel();
	private final JPanel latest = new JPanel(new GridLayout(1, SLOTS, 4, 0));
	private final JPanel rows = new JPanel(new GridLayout(0, 1, 0, 3));
	private final JScrollPane scroll = Dashboard.gridScroll(rows);
	private int page;
	private final JButton newer = Dashboard.button("Newer", () -> showPage(page - 1));
	private final JButton older = Dashboard.button("Older", () -> showPage(page + 1));
	private View view;

	HistoryPanel()
	{
		super(new BorderLayout());
		JPanel top = new JPanel(new BorderLayout(0, 6));
		top.setBackground(BASE);
		top.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
		JLabel heading = label("Latest Unlocks", 16, GOLD);
		heading.setHorizontalAlignment(JLabel.CENTER);
		top.add(heading, BorderLayout.NORTH);
		latest.setToolTipText("Last ten active unlocks in this run, oldest to newest");
		latest.setPreferredSize(new Dimension(0, 52));
		latest.setBackground(BASE);
		top.add(latest, BorderLayout.CENTER);
		JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
		JLabel caption = new JLabel("Search all runs");
		caption.setLabelFor(search);
		tools.add(caption);
		tools.add(search);
		tools.add(newer);
		tools.add(count);
		tools.add(older);
		top.add(tools, BorderLayout.SOUTH);
		add(top, BorderLayout.NORTH);
		rows.setBackground(new Color(16, 18, 22));
		scroll.getVerticalScrollBar().setUnitIncrement(55);
		add(scroll, BorderLayout.CENTER);
		Dashboard.watch(search, () -> showPage(0));
	}

	private void showPage(int index)
	{
		page = Math.max(0, index);
		render(false);
		scroll.getVerticalScrollBar().setValue(0);
	}

	void showView(View next)
	{
		boolean updateUnlocks = next != null && (view == null || view.images.size() != next.images.size()
			|| view.run != next.run || !view.permissions.equals(next.permissions));
		view = next;
		if (next == null)
		{
			page = 0;
			search.setText("");
			latest.removeAll();
			rows.removeAll();
			scroll.getVerticalScrollBar().setValue(0);
			return;
		}
		render(updateUnlocks);
	}

	private void render(boolean updateUnlocks)
	{
		if (view == null)
		{
			return;
		}
		Set<Integer> missing = new LinkedHashSet<>();
		if (updateUnlocks)
		{
			showUnlocks(missing);
		}
		rows.removeAll();
		String term = search.getText().trim().toLowerCase(Locale.ROOT);
		int run = view.runCount;
		int skip = page * PAGE_SIZE;
		boolean more = false;
		for (int i = view.history.size() - 1; i >= 0; i--)
		{
			Rebuild.Event e = view.history.get(i);
			if (e.kind == LOOT || e.kind == PENDING || e.kind == ACTIVE_TICKS || e.kind == GRIND_LOOT || (e.kind == GE_BASELINE && e.id == 0))
			{
				continue;
			}
			int number = run;
			if (e.kind == START)
			{
				run--;
			}
			Entry entry = term.isEmpty() ? null : new Entry(view, e, number);
			if (entry != null && !entry.searchText(view).toLowerCase(Locale.ROOT).contains(term))
			{
				continue;
			}
			if (skip > 0)
			{
				skip--;
				continue;
			}
			if (rows.getComponentCount() == PAGE_SIZE)
			{
				more = true;
				break;
			}
			rows.add(row(entry == null ? new Entry(view, e, number) : entry, missing));
		}
		if (rows.getComponentCount() == 0)
		{
			rows.add(label("No matching entries.", 14, MUTED));
		}
		newer.setEnabled(page > 0);
		older.setEnabled(more);
		count.setText("Page " + (page + 1));
		revalidate();
		repaint();
		if (!missing.isEmpty())
		{
			view.loadImages.accept(List.copyOf(missing));
		}
	}

	private void showUnlocks(Set<Integer> missing)
	{
		// Use the actual grant, not a matching item ID. Later pickups and partial fills
		// must not move an unlock, and a re-lock removes the original grant.
		Deque<Rebuild.Event> unlocks = new ArrayDeque<>();
		for (int i = view.history.size() - 1; i >= 0 && unlocks.size() < SLOTS; i--)
		{
			Rebuild.Event e = view.history.get(i);
			if (e.kind == START)
			{
				break;
			}
			if (e.id > 0 && view.permissions.get(Gear.inventoryId(e.id)) == e
				&& e.kind != REVOKE && e.kind != STARTER && e.kind != BANK_IMPORT
				&& e.kind != COLLECTION_LOG_IMPORT
				&& !(e.kind == DIARY_REWARD && StartingItems.Source.DIARY.name().equals(e.reference)))
			{
				unlocks.addFirst(e);
			}
		}
		latest.removeAll();
		if (unlocks.isEmpty())
		{
			JLabel empty = label("New item unlocks will appear here.", 13, MUTED);
			empty.setHorizontalAlignment(JLabel.CENTER);
			latest.add(empty);
			return;
		}
		for (Rebuild.Event e : unlocks)
		{
			JLabel slot = sprite(Gear.inventoryId(e.id), missing);
			slot.setOpaque(true);
			slot.setBackground(SURFACE);
			slot.setToolTipText(new Entry(view, e, view.runCount).summary());
			slot.getAccessibleContext().setAccessibleName(slot.getToolTipText());
			latest.add(slot);
		}
		while (latest.getComponentCount() < SLOTS)
		{
			latest.add(new JLabel());
		}
	}

	private JLabel sprite(int id, Set<Integer> missing)
	{
		JLabel icon = new JLabel("", JLabel.CENTER);
		icon.setPreferredSize(new Dimension(36, 32));
		if (view.images.containsKey(id))
		{
			view.images.get(id).addTo(icon);
		}
		else if (id > 0)
		{
			missing.add(id);
			icon.setText("…");
		}
		return icon;
	}

	private JPanel row(Entry entry, Set<Integer> missing)
	{
		JPanel row = new JPanel(new BorderLayout(12, 0));
		row.setBackground(rows.getComponentCount() % 2 == 0 ? SURFACE : ALTERNATE);
		row.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
		row.setPreferredSize(new Dimension(0, 52));
		row.setToolTipText(entry.summary());
		JPanel when = new JPanel(new GridLayout(2, 1));
		when.setOpaque(false);
		when.add(label("Run " + entry.run + "   ·   " + entry.time.substring(11), 13, Color.WHITE));
		when.add(label(entry.time.substring(0, 10), 12, MUTED));
		when.setPreferredSize(new Dimension(130, 40));
		row.add(when, BorderLayout.WEST);

		JPanel body = new JPanel(new BorderLayout(10, 0));
		body.setOpaque(false);
		body.add(sprite(entry.sprite, missing), BorderLayout.WEST);
		JPanel details = new JPanel(new GridLayout(2, 1));
		details.setOpaque(false);
		details.add(label(entry.title, 15, Color.WHITE));
		details.add(label(entry.detail, 13, MUTED));
		body.add(details, BorderLayout.CENTER);
		row.add(body, BorderLayout.CENTER);
		if (!entry.gp.isEmpty())
		{
			JPanel value = new JPanel(new BorderLayout(4, 0));
			value.setOpaque(false);
			if (entry.sprite != ItemID.COINS)
			{
				value.add(sprite(ItemID.COINS, missing), BorderLayout.WEST);
			}
			Color color = entry.gp.startsWith("-") ? LOSS : entry.gp.startsWith("+") ? MINT : GOLD;
			value.add(label(entry.gp, 15, color), BorderLayout.CENTER);
			row.add(value, BorderLayout.EAST);
		}
		return row;
	}

	private static final class Entry
	{
		final Rebuild.Event event;
		final int run;
		final String time;
		final String title;
		final String detail;
		final String gp;
		final int sprite;

		Entry(View view, Rebuild.Event e, int run)
		{
			event = e;
			this.run = run;
			time = JournalText.date(e);
			String action = action(e);
			if ((e.kind == PICKUP || e.kind == PICKUP_VALUE || e.kind == GE_BUY)
				&& view.permissions.get(Gear.inventoryId(e.id)) == e)
			{
				action = e.kind == GE_BUY ? "Unlocked on GE" : "Unlocked";
			}
			String item = e.id == 0 ? "" : view.name(e.id);
			String amount = "";
			int icon = e.id;
			switch (e.kind)
			{
				case PICKUP_VALUE:
					item = JournalText.pickup(view, e);
					amount = JournalText.gp(e);
					break;
				case PICKUP:
				case REMOVE_LOOT:
					if (e.amount > 0)
					{
						item += " × " + e.amount;
					}
					break;
				case GE_BUY:
				case GE_SELL:
				case CREDIT_COINS:
				case ADJUST_GP:
				case SUPPLY_COST:
					amount = JournalText.gp(e);
					break;
				case START:
					amount = String.format(Locale.US, "%,d GP", e.amount);
					break;
				case GE_BASELINE:
				case GE_UPDATE:
					if (e.id > 0)
					{
						amount = String.format(Locale.US, "%,d GP reported", e.amount);
					}
					break;
				case BOSS_KC:
					item += " · Observed KC " + e.amount;
					break;
				case GOAL_SETTINGS:
					item += " · Target " + Math.abs(e.amount) + (e.amount < 0 ? " GP" : " KC") + " · " + e.reference;
					break;
				case CHEST_GOAL:
					icon = Chest.sprite(e.id, e.amount);
					item += " · " + Long.bitCount(e.amount) + " selected";
					break;
				case COMPLETE_GOAL:
					if (e.id < 0 && e.raw > 0)
					{
						icon = e.raw;
						item += " · " + view.name(e.raw);
					}
					break;
				default:
					break;
			}
			sprite = icon == 0 && !amount.isEmpty() ? ItemID.COINS : icon;
			title = item.isEmpty() ? action : item;
			detail = item.isEmpty() ? e.note : action + (e.note.isEmpty() ? "" : "   ·   " + e.note);
			gp = amount;
		}

		private static String action(Rebuild.Event e)
		{
			if (Rebuild.reclaim(e))
			{
				return "Death fee";
			}
			if (Rebuild.transfer(e))
			{
				return "Savings";
			}
			switch (e.kind)
			{
				case START: return "Run started";
				case CLEAR: return "Run cleared";
				case PICKUP_VALUE:
				case PICKUP: return "Picked up";
				case ADJUST_GP: return "Wallet adjustment";
				case SUPPLY_COST: return "Supply cost";
				case GE_BUY: return "GE purchase";
				case GE_SELL: return "GE sale";
				case MANUAL_UNLOCK:
					return "inventory".equals(e.reference) ? "Obtained"
						: "chest".equals(e.reference) ? "Chest reward" : "Manual unlock";
				default:
					if (e.kind.name().startsWith("GE_"))
					{
						return "GE " + e.kind.name().substring(3).toLowerCase(Locale.ROOT);
					}
					String name = e.kind.name().replace('_', ' ');
					return name.substring(0, 1) + name.substring(1).toLowerCase(Locale.ROOT);
			}
		}

		String summary()
		{
			return "Run " + run + " · " + time + " · " + title + (event.id > 0 ? " (#" + event.id + ")" : "")
				+ " · " + detail + (gp.isEmpty() ? "" : " · " + gp);
		}

		String searchText(View view)
		{
			return JournalText.line(view, run, event) + summary() + " " + gp.replace(",", "");
		}
	}
}
