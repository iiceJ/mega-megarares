package com.megamegarares;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * The look for one weapon. Saved as JSON, so every field has a default here (older saves that
 * miss a field get it). Percentages are relative to the tuned Obligator look: 100% is that.
 * A colour of null means "follow the main colour".
 */
final class WeaponSetup
{
	String name = "Weapon";
	/** All item ids this setup applies to (charged, uncharged, ornament versions...). */
	List<Integer> itemIds = new ArrayList<>();
	/** The plugin-settings key of this megarare's on/off switch. */
	String builtInKey;
	/**
	 * Versions of one weapon (e.g. the Scythe's ornament kits) share a group id and are shown as
	 * one row with a Version dropdown; each has its own look. Null for single-version weapons.
	 */
	String versionGroup;
	/** The version's name in the dropdown, e.g. "Holy". */
	String versionName;
	/**
	 * How the 3D window first shows this weapon: the angle (degrees, 0 = pointing right, 90 = up)
	 * its heavy end points to. Null for the default diagonal (heavy end down-right).
	 */
	Integer viewAngle;

	ParticleStyle color = ParticleStyle.TOXIC;
	/** ARGB, used when {@link #color} is CUSTOM. */
	int customColor = 0xFF3CDC3C;

	boolean embers = true;
	EmberDesign emberStyle = EmberDesign.CINDERS;
	int emberSize = 100;
	int emberSpeed = 100;
	int emberLifespan = 100;
	int emberAmount = 100;

	/** On by default; players can switch sparks off per weapon in the panel. */
	boolean sparks = true;
	int sparkAmount = 100;
	int sparkSize = 100;
	/** Own spark colour (ARGB), or null to follow the theme. */
	Integer sparkColor;
	/**
	 * Only max hits (as the game marks them) throw a burst of sparks; off (the default) = every hit
	 * does. Off a melee weapon's blade, or at the enemy for a bow or staff.
	 */
	boolean maxHitsOnly;
	/**
	 * How many sparks fly off while the weapon swings fast, in percent of the usual. Built-ins
	 * only, not a player setting: the Scythe throws only a few (and only from the blade once it's
	 * in front of you); most of its sparks come in the burst on the hit.
	 */
	int swingSparkShare = 100;
	/**
	 * A hit's burst of sparks comes from where the weapon meets the enemy, straight in front of you
	 * towards it, instead of off the weapon. Built-ins only (the Scythe), not a player setting.
	 */
	boolean hitSparksAtContact;
	/** Twisted bow, Tumeken's shadow: a burst of sparks off the weapon as each shot is fired. */
	boolean shotSparks = true;
	/**
	 * Amount and size (percent) of that burst off the weapon; the target's burst uses sparkAmount
	 * and sparkSize. -1 = not saved yet: the built-in value is used.
	 */
	int shotSparkAmount = -1;
	int shotSparkSize = -1;
	/** Twisted bow, Tumeken's shadow: a burst of sparks at the target as each shot hits. */
	boolean targetSparks = true;

	boolean innerGlow = true;
	int innerGlowStrength = 100;
	Integer innerGlowColor;

	boolean halo = true;
	int haloSize = 100;
	Integer haloColor;
	int glowStrength = 100;

	boolean trail = true;
	TrailStyle trailStyle = TrailStyle.SOFT;
	Integer trailColor;
	int trailLength = 300;
	int trailStrength = 100;
	/**
	 * Whether the trail stays where it was left in the world, so walking and running leave a
	 * streak behind you (the default). Off: it moves along with you, and only swings leave one.
	 */
	boolean trailWhileMoving = true;

	/**
	 * The trail also follows the arrows or spells this megarare shoots (Twisted bow, Tumeken's
	 * shadow), in the trail's colour, length and strength.
	 */
	boolean shotTrail = true;

	/**
	 * Which version of the built-in look this is. A save with an older one gets the new look when
	 * a megarare's design changes (e.g. the Twisted bow getting its own look).
	 */
	int look;

	/** How close shades must be to count as one pickable part (steps of the game's colour scale). */
	int groupHue = ColorGroups.HUE_STEPS;
	int groupSaturation = ColorGroups.SATURATION_STEPS;
	int groupGrey = ColorGroups.BRIGHTNESS_STEPS_GREY;
	int groupColoured = ColorGroups.BRIGHTNESS_STEPS_COLOURED;

	/**
	 * Faces picked in the 3D window (positions within the weapon's own model), or empty to pick
	 * by colour. Only used while the weapon's model still has {@link #glowFacesOf} faces.
	 */
	List<Integer> glowFaces = new ArrayList<>();
	/** Face count of the weapon model the picked faces belong to; 0 = not picked by face. */
	int glowFacesOf;
	/**
	 * Faces the trail follows (positions within the weapon's own model), e.g. a Scythe's blade.
	 * Built-ins only; empty, or a model without {@link #trailFacesOf} faces, follows the biggest
	 * glowing part instead.
	 */
	List<Integer> trailFaces = new ArrayList<>();
	int trailFacesOf;
	/**
	 * Faces sparks fly from (positions within the weapon's own model), e.g. Tumeken's shadow's
	 * orb. Built-ins only; empty, or a model without {@link #sparkFacesOf} faces, uses
	 * {@link #trailFaces}, or else the glowing parts.
	 */
	List<Integer> sparkFaces = new ArrayList<>();
	int sparkFacesOf;

	/** Fine-tuning which model colours count as the glowing part. */
	List<Integer> extraColors = new ArrayList<>();
	List<Integer> ignoreColors = new ArrayList<>();

	static WeaponSetup of(String name, int... ids)
	{
		WeaponSetup s = new WeaponSetup();
		s.name = name;
		for (int id : ids)
		{
			s.itemIds.add(id);
		}
		return s;
	}

	/** "arrows" or "spells" for a megarare that shoots, else null. */
	String shots()
	{
		if (MegaMegararesConfig.TWISTED_BOW.equals(builtInKey))
		{
			return "arrows";
		}
		return MegaMegararesConfig.SHADOW.equals(builtInKey) ? "spells" : null;
	}

	boolean facePicked()
	{
		return glowFacesOf > 0;
	}

	Palette palette()
	{
		return color == ParticleStyle.CUSTOM || color == null ? Palette.fromColor(argb(customColor)) : color.getPalette();
	}

	static Color argb(int value)
	{
		return new Color(value, true);
	}

	/** The part's own colour if set, otherwise the main colour's glow. */
	static Color orMain(Integer own, Palette main)
	{
		return own == null ? main.getGlow() : argb(own);
	}
}
