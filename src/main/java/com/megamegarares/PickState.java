package com.megamegarares;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import javax.inject.Singleton;

/**
 * "Pick glowing part" mode, shared by the side panel (starts and stops it), the overlay (finds
 * the part under the mouse) and the mouse listener (toggles it on click).
 */
@Singleton
class PickState
{
	/** The weapon being picked for, or null when not picking. */
	volatile WeaponSetup setup;
	/** Colour number of the weapon part under the mouse, or -1. Set by the overlay each frame. */
	volatile int hoveredColor = -1;
	/** Every shade of the part under the mouse that's on the held weapon (empty if none). */
	volatile Set<Integer> hoveredColors = Collections.emptySet();
	/** True when the weapon's glow is picked by face (then clicks change {@link #hoveredFaces}). */
	volatile boolean byFace;
	/** The hovered part's faces, as positions within the weapon's own faces. */
	volatile List<Integer> hoveredFaces = Collections.emptyList();
	/** + mode makes clicked parts glow, - mode stops them. */
	volatile boolean addMode = true;
	/** Colours glowing right now, so a click knows whether to switch a part on or off. */
	volatile Set<Integer> glowing = Collections.emptySet();
	/** Called after a click changed the setup, so the panel can refresh. */
	volatile Runnable onChange;

	boolean isPicking(WeaponSetup s)
	{
		return s != null && setup == s;
	}

	void stop()
	{
		setup = null;
		hoveredColor = -1;
		hoveredColors = Collections.emptySet();
	}

	/** Switches one colour part's glow: glowing parts stop, the rest start. */
	static void toggle(WeaponSetup s, int color, boolean glowingNow)
	{
		Integer c = color;
		if (glowingNow)
		{
			s.extraColors.remove(c);
			if (!s.ignoreColors.contains(c))
			{
				s.ignoreColors.add(c);
			}
		}
		else
		{
			s.ignoreColors.remove(c);
			if (!s.extraColors.contains(c))
			{
				s.extraColors.add(c);
			}
		}
	}
}
