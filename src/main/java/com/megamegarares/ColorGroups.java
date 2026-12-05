package com.megamegarares;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Groups a model's colours into "parts" a player can pick for glowing. Colours are the game's
 * packed HSL: 64 hues, 8 saturation levels, 128 brightness levels. Two shades are one part when
 * they're within a few steps of each other on all three; greys (no saturation) only group with
 * greys, and their hue is ignored. Each part is built around its most common shade, so the
 * numbers directly set how wide a part is, even on long smooth gradients.
 */
final class ColorGroups
{
	/** Default steps apart two shades may be and still count as one part (players can change them). */
	static final int HUE_STEPS = 3;
	static final int SATURATION_STEPS = 2;
	static final int BRIGHTNESS_STEPS_GREY = 12;
	static final int BRIGHTNESS_STEPS_COLOURED = 24;

	private final int hueSteps;
	private final int saturationSteps;
	private final int greySteps;
	private final int colouredSteps;

	private ColorGroups(int hueSteps, int saturationSteps, int greySteps, int colouredSteps)
	{
		this.hueSteps = hueSteps;
		this.saturationSteps = saturationSteps;
		this.greySteps = greySteps;
		this.colouredSteps = colouredSteps;
	}

	/** Colour -> part id, with this weapon's grouping steps. */
	static Map<Integer, Integer> group(Collection<Integer> colors, WeaponSetup s)
	{
		return new ColorGroups(s.groupHue, s.groupSaturation, s.groupGrey, s.groupColoured).groupAll(colors);
	}

	/** Colour -> part id with the default steps. */
	static Map<Integer, Integer> group(Collection<Integer> colors)
	{
		return new ColorGroups(HUE_STEPS, SATURATION_STEPS, BRIGHTNESS_STEPS_GREY, BRIGHTNESS_STEPS_COLOURED).groupAll(colors);
	}

	/**
	 * Colour -> part id. Shades are taken from most to least common; each one joins the first part
	 * whose anchor (its most common shade) is close enough, otherwise it starts a new part. Joining
	 * by the anchor, not by any member, stops long smooth gradients chaining into one huge part.
	 * Pass every face's colour (repeats included): how often a colour appears decides the anchors.
	 */
	private Map<Integer, Integer> groupAll(Collection<Integer> colors)
	{
		Map<Integer, Integer> count = new HashMap<>();
		for (int col : colors)
		{
			count.merge(col, 1, Integer::sum);
		}
		List<Integer> byCount = new ArrayList<>(count.keySet());
		byCount.sort((x, y) ->
		{
			int c = Integer.compare(count.get(y), count.get(x));
			return c != 0 ? c : Integer.compare(x, y);
		});

		List<Integer> anchors = new ArrayList<>();
		Map<Integer, Integer> out = new HashMap<>();
		for (int col : byCount)
		{
			int part = -1;
			for (int anchor : anchors)
			{
				if (samePart(anchor, col))
				{
					part = anchor;
					break;
				}
			}
			if (part < 0)
			{
				anchors.add(col);
				part = col;
			}
			out.put(col, part);
		}
		return out;
	}

	private boolean samePart(int a, int b)
	{
		int hueA = (a >> 10) & 63;
		int satA = (a >> 7) & 7;
		int lightA = a & 127;
		int hueB = (b >> 10) & 63;
		int satB = (b >> 7) & 7;
		int lightB = b & 127;
		boolean greyA = satA == 0;
		boolean greyB = satB == 0;
		if (greyA != greyB)
		{
			return false;
		}
		if (Math.abs(lightA - lightB) > (greyA ? greySteps : colouredSteps))
		{
			return false;
		}
		if (greyA)
		{
			// a grey's hue means nothing
			return true;
		}
		// hue wraps around (63 is next to 0)
		int hue = Math.abs(hueA - hueB);
		hue = Math.min(hue, 64 - hue);
		return hue <= hueSteps && Math.abs(satA - satB) <= saturationSteps;
	}
}
