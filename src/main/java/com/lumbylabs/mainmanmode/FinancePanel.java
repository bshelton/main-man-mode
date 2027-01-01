package com.lumbylabs.mainmanmode;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import static com.lumbylabs.mainmanmode.Dashboard.button;
import static com.lumbylabs.mainmanmode.Dashboard.row;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.ADJUST_GP;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.LOOT;

/** Owns the Finances tab and submits confirmed wallet changes through the current view. */
final class FinancePanel extends JPanel
{
	interface PriceLookup
	{
		/** Fetch item prices on the client thread and return the result to Swing. */
		void read(Set<Integer> ids, Consumer<Map<Integer, Long>> callback);
	}

	private final Dashboard dashboard;
	private View view;
	private final JComboBox<String> moneyFilter = new JComboBox<>(new String[]{"All entries", "Income", "Spending", "Manual", "Grand Exchange", "Savings", "Pickups", "Supplies", "Death fees"});
	private final JLabel available = RunSetup.label("", 16, RunSetup.MINT);
	private final JLabel savings = RunSetup.label("", 16, RunSetup.GOLD);
	private final JLabel holds = RunSetup.label("", 16, RunSetup.MUTED);
	private final ProfitPanel profit = new ProfitPanel();
	private final JButton withdraw = button("Withdraw", () -> transfer(true));
	private final WalletLedger ledger = new WalletLedger();

	/** Connect the balance summary, transaction filters and wallet actions to the dashboard. */
	FinancePanel(Dashboard dashboard, PriceLookup lookup)
	{
		super(new BorderLayout(0, 6));
		this.dashboard = dashboard;
		moneyFilter.getAccessibleContext().setAccessibleName("Ledger entries");
		JPanel finances = row();
		finances.add(button("Add income", () -> adjust(true)));
		finances.add(button("Recover Moons", () -> recoverMoons(lookup)));
		finances.add(button("Log expense", () -> adjust(false)));
		finances.add(button("Save GP", () -> transfer(false)));
		finances.add(withdraw);
		finances.add(moneyFilter);
		moneyFilter.addActionListener(e -> ledger.showView(view, moneyFilter.getSelectedIndex()));
		JPanel financeHeader = new JPanel(new BorderLayout(0, 8));
		JPanel balances = new JPanel(new BorderLayout(0, 7));
		JPanel walletTotals = new JPanel(new GridLayout(1, 3, 6, 0));
		walletTotals.add(walletTile("Available", available));
		walletTotals.add(walletTile("Savings", savings));
		walletTotals.add(walletTile("GE holds", holds));
		balances.add(walletTotals, BorderLayout.NORTH);
		balances.add(profit, BorderLayout.CENTER);
		financeHeader.add(balances, BorderLayout.NORTH);
		financeHeader.add(finances, BorderLayout.CENTER);
		add(financeHeader, BorderLayout.NORTH);
		add(ledger, BorderLayout.CENTER);
	}

	/** Discard the previous run's balances, selection and profit details on a profile or run change. */
	void clear()
	{
		view = null;
		ledger.showView(null, 0);
		available.setText("");
		savings.setText("");
		holds.setText("");
		profit.updateProfit(null);
		moneyFilter.setSelectedIndex(0);
	}

	/** Keep the latest view for wallet actions even when the ledger rows have not changed. */
	void showView(View current, boolean ledgerChanged)
	{
		view = current;
		profit.updateProfit(view.profit);
		if (ledgerChanged)
		{
			refreshLedger();
		}
	}

	/** Refresh spendable GP, savings and reserved funds before rendering the selected transaction filter. */
	private void refreshLedger()
	{
		available.setForeground(view.shortfall > 0 ? RunSetup.GOLD : RunSetup.MINT);
		available.setText(view.shortfall > 0 ? String.format("0 GP  ·  %,d short", view.shortfall) : view.gp + " GP");
		available.setToolTipText(view.shortfall > 0 ? String.format("Next %,d GP covers outstanding costs", view.shortfall) : null);
		savings.setText(String.format("%,d GP", view.savedGp));
		holds.setText(String.format("%,d GP", view.reserved));
		withdraw.setEnabled(!view.savings.isEmpty());
		ledger.showView(view, moneyFilter.getSelectedIndex());
	}

	/** Pair a balance caption with a label that can be updated without rebuilding the tab. */
	private static JPanel walletTile(String caption, JLabel amount)
	{
		JPanel tile = new JPanel(new GridLayout(2, 1));
		tile.setBackground(RunSetup.SURFACE);
		tile.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
		tile.add(RunSetup.label(caption, 12, RunSetup.MUTED));
		tile.add(amount);
		return tile;
	}

	/** Find wholly uncredited chests and request prices only for rolls without a recorded value. */
	private void recoverMoons(PriceLookup lookup)
	{
		View v = view;
		Map<Rebuild.Event, List<Rebuild.Event>> missed = LunarRewards.missed(v.history, v.pending);
		if (missed.isEmpty())
		{
			dashboard.alert("No fully uncredited Lunar Chests were found in this run.");
			return;
		}
		Set<Integer> ids = new HashSet<>();
		missed.forEach((roll, drops) ->
		{
			if (roll.kind == LOOT)
			{
				drops.forEach(drop -> ids.add(drop.id));
			}
		});
		lookup.read(ids, prices ->
		{
			if (view != null && view.run == v.run && view.player.equals(v.player))
			{
				showMoons(v, missed, prices);
			}
		});
	}

	/** Preview recoverable values and submit only the chests the player confirms keeping in full. */
	private void showMoons(View v, Map<Rebuild.Event, List<Rebuild.Event>> missed, Map<Integer, Long> prices)
	{
		Map<Rebuild.Event, Long> values = new LinkedHashMap<>();
		missed.forEach((roll, drops) ->
		{
			long value = LunarRewards.value(roll, drops, prices);
			if (value > 0)
			{
				values.put(roll, value);
			}
		});
		if (values.isEmpty())
		{
			dashboard.alert("No prices available for these chests. Try again later.");
			return;
		}
		List<Rebuild.Event> rolls = new ArrayList<>(values.keySet());
		String[] labels = rolls.stream().map(roll -> JournalText.date(roll) + (roll.kind == LOOT ? "    Est. " : "    ")
			+ String.format("%,d GP    ", values.get(roll))
			+ (missed.get(roll).size() == 1 ? v.name(missed.get(roll).get(0).id) : missed.get(roll).size() + " stacks"))
			.toArray(String[]::new);
		JList<String> list = new JList<>(labels);
		list.setVisibleRowCount(Math.min(8, rolls.size()));
		JLabel total = new JLabel("0 GP");
		list.addListSelectionListener(e -> total.setText(String.format("%,d GP",
			Arrays.stream(list.getSelectedIndices()).mapToLong(i -> values.get(rolls.get(i))).sum())));
		if (dashboard.confirm("Recover Moons", new Object[]{"Select only chests you kept in full and haven't credited manually.",
			"Estimates use current prices and exclude unpriced items.", new JScrollPane(list), total}))
		{
			int[] selected = list.getSelectedIndices();
			v.edit.accept(s ->
			{
				for (int i : selected)
				{
					LunarRewards.recover(s, rolls.get(i), missed.get(rolls.get(i)), prices);
				}
			});
		}
	}

	/** Validate a manual credit or expense against the displayed balance and record a signed GP adjustment. */
	private void adjust(boolean income)
	{
		View v = view;
		JTextField amount = new JTextField();
		JTextField reason = new JTextField();
		String title = income ? "Add income" : "Log expense";
		ChangeCard preview = ChangeCard.wallet(v, amount, income);
		while (dashboard.confirm(title, new Object[]{preview, "Amount (GP, k or m)", amount,
			income ? "Source (optional)" : "Reason (optional)", reason}))
		{
			try
			{
				long value = RunSetup.parseGP(amount.getText());
				String note = reason.getText().trim();
				if (value == 0 || (income ? value > Long.MAX_VALUE - v.balance : value > v.balance))
				{
					throw new NumberFormatException();
				}
				v.edit.accept(s -> s.apply(Rebuild.Event.action(ADJUST_GP, 0, income ? value : -value, "",
					note.isBlank() ? title : note)));
				return;
			}
			catch (NumberFormatException ex)
			{
				dashboard.alert(income ? "Enter a positive GP amount." : "Enter a positive amount within your available GP.");
			}
		}
	}

	/** Move spendable GP into a named savings pot or withdraw up to the selected pot's balance. */
	private void transfer(boolean withdrawing)
	{
		View v = view;
		JComboBox<String> pots = new JComboBox<>();
		pots.setEditable(!withdrawing);
		v.savings.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).forEach(pots::addItem);
		JLabel balance = new JLabel();
		Runnable showBalance = () -> balance.setText(String.format("In this pot: %,d GP",
			v.savings.getOrDefault(String.valueOf(pots.getSelectedItem()), 0L)));
		if (pots.getItemCount() > 0)
		{
			showBalance.run();
		}
		pots.addActionListener(e -> showBalance.run());
		JTextField amount = new JTextField();
		String title = withdrawing ? "Withdraw GP" : "Save GP";
		ChangeCard preview = ChangeCard.wallet(v, amount, withdrawing);
		while (dashboard.confirm(title, new Object[]{preview, withdrawing ? "Savings pot" : "Choose or name a pot",
			pots, balance, "Amount (GP, k or m)", amount}))
		{
			String name = (withdrawing ? pots.getSelectedItem() : pots.getEditor().getItem()).toString().strip();
			try
			{
				long value = RunSetup.parseGP(amount.getText());
				if (name.isEmpty() || name.length() > 40 || value == 0
					|| value > (withdrawing ? v.savings.getOrDefault(name, 0L) : v.balance))
				{
					throw new NumberFormatException();
				}
				v.edit.accept(s -> s.moveSavings(name, value, withdrawing));
				return;
			}
			catch (NumberFormatException ex)
			{
				dashboard.alert("Use a pot name of 1–40 characters and a positive amount within the balance.");
			}
		}
	}
}
