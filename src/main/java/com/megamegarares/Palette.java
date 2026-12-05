package com.megamegarares;

import java.awt.Color;
import lombok.Getter;

/** The three colours every effect is drawn with. */
@Getter
final class Palette
{
	/** Bright centre of embers. */
	private final Color core;
	/** Soft halo around embers, the weapon glow and the trail. */
	private final Color glow;
	/** Sparks thrown off when the weapon swings. */
	private final Color spark;

	Palette(Color core, Color glow, Color spark)
	{
		this.core = core;
		this.glow = glow;
		this.spark = spark;
	}

	/** The same colours, more see-through ({@code k} below 1). Above 1 they can't get more solid. */
	Palette faded(float k)
	{
		if (k >= 1f)
		{
			return this;
		}
		return new Palette(fade(core, k), fade(glow, k), fade(spark, k));
	}

	private static Color fade(Color c, float k)
	{
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.round(c.getAlpha() * Math.max(0f, k)));
	}

	/** Builds the lighter shades from one picked colour, keeping its opacity. */
	static Palette fromColor(Color c)
	{
		return new Palette(towardWhite(c, 0.65f), c, towardWhite(c, 0.35f));
	}

	private static Color towardWhite(Color c, float t)
	{
		return new Color(
			Math.round(c.getRed() + (255 - c.getRed()) * t),
			Math.round(c.getGreen() + (255 - c.getGreen()) * t),
			Math.round(c.getBlue() + (255 - c.getBlue()) * t),
			c.getAlpha());
	}
}
