package com.megamegarares;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

/**
 * The quick settings: one intensity slider, the megarares on or off, and a switch for the
 * advanced side panel (every effect setting, and picking the glowing parts).
 */
@ConfigGroup(SetupStore.GROUP)
public interface MegaMegararesConfig extends Config
{
	String OBLIGATOR = "obligatorEnabled";
	String SCYTHE = "scytheEnabled";
	String TWISTED_BOW = "twistedBowEnabled";
	String SHADOW = "shadowEnabled";
	String SHOW_PANEL = "showPanel";

	@ConfigSection(
		name = "Megarares",
		description = "Turn effects on or off per megarare",
		position = 2
	)
	String megararesSection = "megarares";

	@ConfigItem(
		keyName = OBLIGATOR,
		name = "Obligator",
		description = "Effects on the Obligator",
		position = 0,
		section = megararesSection
	)
	default boolean obligator()
	{
		return true;
	}

	@Range(min = 0, max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "obligatorIntensity",
		name = "Obligator intensity",
		description = "Turns all effects up or down. 100% is the default.",
		position = 1,
		section = megararesSection
	)
	default int obligatorIntensity()
	{
		return 100;
	}

	@ConfigItem(
		keyName = SCYTHE,
		name = "Scythe of Vitur",
		description = "Effects on the Scythe of Vitur (all kits)",
		position = 2,
		section = megararesSection
	)
	default boolean scythe()
	{
		return true;
	}

	@Range(min = 0, max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "scytheIntensity",
		name = "Scythe of Vitur intensity",
		description = "Turns all effects up or down. 100% is the default.",
		position = 3,
		section = megararesSection
	)
	default int scytheIntensity()
	{
		return 100;
	}

	@ConfigItem(
		keyName = TWISTED_BOW,
		name = "Twisted bow",
		description = "Effects on the Twisted bow",
		position = 4,
		section = megararesSection
	)
	default boolean twistedBow()
	{
		return true;
	}

	@Range(min = 0, max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "twistedBowIntensity",
		name = "Twisted bow intensity",
		description = "Turns all effects up or down. 100% is the default.",
		position = 5,
		section = megararesSection
	)
	default int twistedBowIntensity()
	{
		return 100;
	}

	@ConfigItem(
		keyName = SHADOW,
		name = "Tumeken's shadow",
		description = "Effects on Tumeken's shadow",
		position = 6,
		section = megararesSection
	)
	default boolean shadow()
	{
		return true;
	}

	@Range(min = 0, max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "shadowIntensity",
		name = "Tumeken's shadow intensity",
		description = "Turns all effects up or down. 100% is the default.",
		position = 7,
		section = megararesSection
	)
	default int shadowIntensity()
	{
		return 100;
	}

	@ConfigItem(
		keyName = SHOW_PANEL,
		name = "Show sidebar panel",
		description = "Adds a sidebar button where you can change every effect",
		position = 0
	)
	default boolean showPanel()
	{
		return true;
	}

	@ConfigItem(
		keyName = "pulsingGlow",
		name = "Pulsing glow",
		description = "The glow slowly brightens and dims instead of staying steady",
		position = 1
	)
	default boolean pulsingGlow()
	{
		return false;
	}
}
