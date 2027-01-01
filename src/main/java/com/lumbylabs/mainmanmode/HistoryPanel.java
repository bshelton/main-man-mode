package com.lumbylabs.mainmanmode;

import java.awt.BorderLayout;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;

/** Searches the full account journal, including runs archived before the current one. */
final class HistoryPanel extends JPanel
{
	private static final int PAGE_SIZE = 100;
	private final JTextField search = new JTextField(18);
	private final JTextArea output = new JTextArea();
	private int page;
	private final JButton newer = Dashboard.button("Newer", () -> showPage(page - 1));
	private final JButton older = Dashboard.button("Older", () -> showPage(page + 1));
	private final JLabel count = new JLabel();
	private View view;

	/** Bind search and page navigation to the account journal on the Swing thread. */
	HistoryPanel()
	{
		super(new BorderLayout());
		JPanel controls = Dashboard.row();
		JLabel label = new JLabel("Search all runs");
		label.setLabelFor(search);
		controls.add(label);
		controls.add(search);
		controls.add(newer);
		controls.add(count);
		controls.add(older);
		add(controls, BorderLayout.NORTH);
		output.setEditable(false);
		output.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
		add(new JScrollPane(output), BorderLayout.CENTER);
		Dashboard.watch(search, () -> showPage(0));
	}

	/**
	 * Retain the current page on refresh. A null snapshot clears the previous account's search and
	 * results.
	 */
	void showView(View current)
	{
		view = current;
		if (current == null)
		{
			page = 0;
			search.setText("");
			output.setText("");
			return;
		}
		showPage(page);
	}

	/** Count matching rows across run boundaries, stopping one match past the requested page. */
	private void showPage(int index)
	{
		if (view == null)
		{
			return;
		}
		page = Math.max(0, index);
		int offset = page * PAGE_SIZE;
		String term = search.getText().toLowerCase(Locale.ROOT);
		StringBuilder result = new StringBuilder();
		int matches = 0;
		int run = view.runCount;
		for (int i = view.history.size() - 1; i >= 0; i--)
		{
			Rebuild.Event event = view.history.get(i);
			if ((event.kind == GE_BASELINE && event.id == 0) || event.kind == ACTIVE_TICKS || event.kind == GRIND_LOOT)
			{
				continue;
			}
			// START belongs to the run it opens. Cross the boundary even when search hides it.
			int eventRun = run;
			if (event.kind == START)
			{
				run--;
			}
			// With no search, skip entire pages without formatting their rows.
			if (term.isEmpty() && matches < offset)
			{
				matches++;
				continue;
			}
			String line = JournalText.line(view, eventRun, event);
			if (!term.isEmpty() && !line.toLowerCase(Locale.ROOT).contains(term))
			{
				continue;
			}
			// One extra match tells us whether to enable Older without scanning every run.
			if (++matches > offset + PAGE_SIZE)
			{
				break;
			}
			if (matches > offset)
			{
				result.append(line);
			}
		}
		newer.setEnabled(page > 0);
		older.setEnabled(matches > offset + PAGE_SIZE);
		count.setText("Page " + (page + 1));
		String text = result.length() == 0 ? "No matching entries." : result.toString();
		if (!output.getText().equals(text))
		{
			output.setText(text);
			output.setCaretPosition(0);
		}
	}
}
