package io.github.wojtacho.obsidian;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ObsidianCore implements ClientModInitializer {
	public static final String MOD_ID = "obsidiancore";
	public static final Logger LOG = LoggerFactory.getLogger("Obsidian Core");

	@Override
	public void onInitializeClient() {
		io.github.wojtacho.obsidian.pacing.ThreadPacing.start();
		ObsidianConfig c = ObsidianConfig.get();
		LOG.info("Obsidian Core ready (sign text {} blocks, hidden sign side culling {}, block entities {} blocks)",
				c.signTextDistance, c.cullHiddenSignSide ? "on" : "off", c.blockEntityDistance);
	}
}
