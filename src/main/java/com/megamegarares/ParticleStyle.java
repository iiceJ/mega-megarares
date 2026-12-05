package com.megamegarares;

import java.awt.Color;
import lombok.Getter;

public enum ParticleStyle
{
	TOXIC("Toxic", new Palette(new Color(215, 255, 130), new Color(60, 220, 60), new Color(170, 255, 90))),
	BLOOD("Blood", new Palette(new Color(255, 175, 155), new Color(205, 20, 20), new Color(255, 85, 60))),
	VOID("Void", new Palette(new Color(235, 200, 255), new Color(125, 45, 205), new Color(185, 115, 255))),
	HOLY("Holy", new Palette(new Color(255, 250, 225), new Color(255, 200, 60), new Color(255, 232, 145))),
	/** A wraith: pale ghostly cores in dark charcoal smoke. */
	WRAITH("Wraith", new Palette(new Color(222, 228, 238), new Color(46, 46, 54), new Color(168, 172, 184))),
	/** Uses the Custom color setting. */
	CUSTOM("Custom", null);

	private final String name;
	/** Hand-tuned colours; null for CUSTOM. */
	@Getter
	private final Palette palette;

	ParticleStyle(String name, Palette palette)
	{
		this.name = name;
		this.palette = palette;
	}

	@Override
	public String toString()
	{
		return name;
	}
}
