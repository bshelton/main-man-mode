package com.lumbylabs.mainmanmode;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import static com.lumbylabs.mainmanmode.Rebuild.Kind.*;

/** Converts stored events to display text shared by History, Finances and reward recovery. */
final class JournalText
{
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
		.withZone(ZoneId.systemDefault());

	private JournalText() {}

	/** Format the event timestamp in the player's system time zone. */
	static String date(Rebuild.Event event)
	{
		return DATE.format(Instant.ofEpochMilli(event.time));
	}

	/** Convert a stored purchase price to a debit. Other wallet events already carry their sign. */
	static long signedAmount(Rebuild.Event event)
	{
		return event.kind == GE_BUY ? -event.amount : event.amount;
	}

	/** Format a wallet change with an explicit sign and thousands separators. */
	static String gp(Rebuild.Event event)
	{
		return String.format("%+,d GP", signedAmount(event));
	}

	/** For PICKUP_VALUE, raw stores the quantity because amount holds the total GP value. */
	static String pickup(View view, Rebuild.Event event)
	{
		return view.name(event.id) + " × " + event.raw;
	}

	/** Build the searchable History row, including its run number and a single trailing newline. */
	static String line(View view, int run, Rebuild.Event event)
	{
		return "Run " + run + "    " + date(event) + "    " + action(event) + "    "
			+ details(view, event) + "    " + event.note.replace('•', '|') + "\n";
	}

	/** Translate shared journal kinds into the specific action the player took. */
	private static String action(Rebuild.Event event)
	{
		if (Rebuild.reclaim(event))
		{
			return "DEATH FEE";
		}
		if (Rebuild.transfer(event))
		{
			return "SAVINGS";
		}
		if (event.kind == MANUAL_UNLOCK)
		{
			if ("inventory".equals(event.reference))
			{
				return "OBTAINED";
			}
			if ("chest".equals(event.reference))
			{
				return "CHEST REWARD";
			}
		}
		return event.kind.name();
	}

	/** Interpret the ID, raw value and amount according to the event kind before displaying them. */
	private static String details(View view, Rebuild.Event event)
	{
		int id = event.id;
		long amount = event.amount;
		switch (event.kind)
		{
			case CLEAR:
				return "";
			case GE_BUY:
			case GE_SELL:
			case CREDIT_COINS:
			case ADJUST_GP:
			case SUPPLY_COST:
				return gp(event);
			case PICKUP_VALUE:
				return pickup(view, event) + "    " + gp(event);
			case BOSS_KC:
				return "Observed KC " + amount;
			case GOAL_SETTINGS:
				return view.name(id) + " | Target " + Math.abs(amount)
					+ (amount < 0 ? " GP" : " KC") + " | " + event.reference;
			case GE_UPDATE:
			case GE_BASELINE:
				return id == 0 ? "" : view.name(id) + " | " + amount + " GP reported";
			default:
				break;
		}
		// Negative IDs represent grouped goals. Their amounts can encode a selection of items.
		if (id < 0)
		{
			if (event.kind == CHEST_GOAL)
			{
				return view.name(id) + " · " + Long.bitCount(amount) + " selected";
			}
			if (event.kind == COMPLETE_GOAL && event.raw > 0)
			{
				return view.name(id) + " · " + view.name(event.raw);
			}
			return view.name(id);
		}
		return id == 0 ? amount + " GP" : view.name(id) + " (#" + id + ")" + (amount > 0 ? " × " + amount : "");
	}
}
