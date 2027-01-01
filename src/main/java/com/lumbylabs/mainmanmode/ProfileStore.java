package com.lumbylabs.mainmanmode;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

@Slf4j
final class ProfileStore
{
	private static final int VERSION = 1;

	/** Load optional drop data without making journal access depend on the drop table. */
	private static Rebuild newState()
	{
		try
		{
			return new Rebuild(DropSources.load());
		}
		catch (IOException | RuntimeException ex)
		{
			// A missing drop table should disable KC, not access to the journal.
			log.debug("Unable to load drop sources for grind KC", ex);
			return new Rebuild();
		}
	}

	// Each profile load gets its own queue. Replace an unstarted full snapshot
	// with the newer one, but never modify a snapshot the writer has claimed.
	static final class PendingSave
	{
		private final AtomicReference<List<Rebuild.Event>> latest = new AtomicReference<>();

		/** Replace the pending snapshot and return true only when a new writer needs to be scheduled. */
		boolean offer(List<Rebuild.Event> events)
		{
			return latest.getAndSet(events) == null;
		}

		/** Take the latest full snapshot, leaving the queue open for the next save. */
		List<Rebuild.Event> claim()
		{
			return latest.getAndSet(null);
		}
	}

	/** Validate the schema and profile, then replay each event in order to reconstruct the run. */
	static Rebuild decode(Reader input, String key) throws IOException
	{
		JsonReader in = new JsonReader(input);
		in.beginObject();
		Rebuild.require(in.nextName().equals("schema") && in.nextInt() == VERSION);
		Rebuild.require(in.nextName().equals("profile") && in.nextString().equals(key));
		Rebuild.require(in.nextName().equals("events"));
		in.beginArray();
		Rebuild state = newState();
		while (in.hasNext())
		{
			in.beginArray();
			long time = in.nextLong();
			Rebuild.Kind kind = Rebuild.Kind.valueOf(in.nextString());
			int id = in.nextInt();
			int raw = in.nextInt();
			long amount = in.nextLong();
			String reference = in.nextString();
			String note = in.nextString();
			// Normalize old run names before replay and sync comparison. Leave user notes intact.
			if (kind == Rebuild.Kind.START && ("PvM rebuild".equals(note) || "Bronzeman Mode".equals(note)))
			{
				note = Rebuild.MODE;
			}
			state.apply(new Rebuild.Event(time, kind, id, raw, amount, reference, note));
			in.endArray();
		}
		in.endArray();
		in.endObject();
		Rebuild.require(in.peek() == JsonToken.END_DOCUMENT && state.runCount > 0);
		// Retain fill evidence only while replaying legacy manual decisions.
		state.exchange.pending.clear();
		return state;
	}

	/** Write a complete profile journal in the field order expected by decode. */
	static void encode(Writer output, String key, List<Rebuild.Event> events) throws IOException
	{
		JsonWriter out = new JsonWriter(output);
		out.beginObject().name("schema").value(VERSION).name("profile").value(key).name("events").beginArray();
		for (Rebuild.Event e : events)
		{
			out.beginArray().value(e.time).value(e.kind.name()).value(e.id).value(e.raw)
				.value(e.amount).value(e.reference).value(e.note).endArray();
		}
		out.endArray().endObject();
		out.flush();
	}

	/** Start fresh only if both the journal and its backup are absent. Preserve the first valid local copy. */
	static Rebuild load(Filepath dir, String key) throws IOException
	{
		Filepath file = dir.joinSegment(key + ".json");
		if (!file.exists())
		{
			Rebuild.require(!dir.joinSegment(key + ".bak").exists());
			return newState();
		}
		try (Reader in = file.openBufferedReader())
		{
			Rebuild local = decode(in, key);
			Filepath original = dir.joinSegment(key + ".before-sync");
			if (!original.exists())
			{
				file.copyTo(original);
			}
			return local;
		}
	}

	/** Preserve a separate copy of a conflicting history before replacing the active save. */
	static void archive(Filepath dir, String key, List<Rebuild.Event> events) throws IOException
	{
		Filepath file = dir.joinSegment(key + ".conflict-" + UUID.randomUUID() + ".json");
		try (var writer = file.openBufferedWriter(StandardOpenOption.CREATE_NEW))
		{
			encode(writer, key, events);
		}
	}

	/** Write a temporary journal and retain the previous local file as a backup during replacement. */
	static void save(Filepath dir, String key, List<Rebuild.Event> events) throws IOException
	{
		dir.createDirectories();
		Filepath file = dir.joinSegment(key + ".json");
		Filepath temp = dir.createTempFile("run-", ".tmp");
		try
		{
			try (Writer out = temp.openBufferedWriter())
			{
				encode(out, key, events);
			}
			if (file.exists())
			{
				file.copyTo(dir.joinSegment(key + ".bak"), StandardCopyOption.REPLACE_EXISTING);
			}
			temp.moveTo(file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		finally
		{
			temp.deleteIfExists();
		}
	}
}
