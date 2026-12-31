package com.rebuildmode;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import static com.rebuildmode.Rebuild.Kind.*;

/** Converts stored events to display text shared by History, Finances and reward recovery. */
final class JournalText
{
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
		.withZone(ZoneId.systemDefault());

	private JournalText() {}

	static String date(Rebuild.Event event)
	{
		return DATE.format(Instant.ofEpochMilli(event.time));
	}

	// Purchases store a positive price. Other wallet events already carry their sign.
	static long signedAmount(Rebuild.Event event)
	{
		return event.kind == GE_BUY ? -event.amount : event.amount;
	}

	static String gp(Rebuild.Event event)
	{
		return String.format("%+,d GP", signedAmount(event));
	}

	static String pickup(View view, Rebuild.Event event)
	{
		// PICKUP_VALUE stores quantity in raw because amount holds the total GP value.
		return view.name(event.id) + " × " + event.raw;
	}

	static String line(View view, int run, Rebuild.Event event)
	{
		return "Run " + run + "    " + date(event) + "    " + action(event) + "    "
			+ details(view, event) + "    " + event.note.replace('•', '|') + "\n";
	}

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
