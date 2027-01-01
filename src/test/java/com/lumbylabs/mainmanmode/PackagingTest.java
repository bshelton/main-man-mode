package com.lumbylabs.mainmanmode;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import javax.imageio.ImageIO;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.util.ImageUtil;
import org.junit.Test;
import static org.junit.Assert.*;

public class PackagingTest
{
	@Test
	public void hubListingMatchesPlugin() throws IOException
	{
		Properties listing = new Properties();
		try (InputStream input = Files.newInputStream(Path.of("runelite-plugin.properties")))
		{
			listing.load(input);
		}
		PluginDescriptor descriptor = MainManModePlugin.class.getAnnotation(PluginDescriptor.class);
		assertEquals(descriptor.name(), listing.getProperty("displayName"));
		assertEquals(descriptor.description(), listing.getProperty("description"));
		assertEquals(MainManModePlugin.class.getName(), listing.getProperty("plugins"));
		assertEquals("Lumby Labs", listing.getProperty("author"));
		assertEquals("standard", listing.getProperty("build"));
	}

	@Test
	public void toolbarResourceMatchesHubIcon() throws IOException
	{
		BufferedImage small = ImageUtil.loadImageResource(MainManModePlugin.class, "icon.png");
		BufferedImage hub = ImageIO.read(Path.of("icon.png").toFile());
		assertEquals(16, small.getWidth());
		assertEquals(16, small.getHeight());
		assertEquals(48, hub.getWidth());
		assertEquals(48, hub.getHeight());
		// Both sizes are sampled from the original artwork to retain the angled edges.
		BufferedImage reference = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB_PRE);
		var graphics = reference.createGraphics();
		graphics.drawImage(hub.getScaledInstance(16, 16, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null);
		graphics.dispose();
		long error = 0;
		for (int y = 0; y < 16; y++)
		{
			for (int x = 0; x < 16; x++)
			{
				int actual = small.getRGB(x, y);
				int expected = reference.getRGB(x, y);
				int alpha = actual >>> 24;
				int expectedAlpha = expected >>> 24;
				error += Math.abs(alpha - expectedAlpha);
				for (int shift = 0; shift < 24; shift += 8)
				{
					error += Math.abs((actual >> shift & 255) * alpha - (expected >> shift & 255) * expectedAlpha) / 255;
				}
			}
		}
		assertTrue("Toolbar and Hub icons differ", error < 16 * 16 * 4 * 10);
	}
}
