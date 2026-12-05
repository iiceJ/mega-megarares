package com.megamegarares;

import java.util.Arrays;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.events.GameTick;
import net.runelite.api.kit.KitType;
import net.runelite.client.eventbus.Subscribe;

/**
 * Finds exactly which faces of your character's model are the weapon. The game builds that model
 * by joining your gear's models one after another, so the weapon is one unbroken run of faces.
 * Whenever your gear changes, this builds the model once more without the weapon (between frames,
 * so it never shows) and compares: the faces that disappear are the weapon. Colours can't fool it,
 * and neither can hands gripping the weapon.
 */
@Singleton
class WeaponFaceFinder
{
	private final Client client;
	private final SetupStore setupStore;
	/** The weapon's faces as handed out each frame (no new array per frame). */
	private final int[] block = new int[2];

	/** The gear the result belongs to; recomputed when it changes. */
	private int gearSignature;
	private boolean measured;
	/**
	 * The measurement can be off (a model caught mid-change): it's measured again each tick while
	 * the weapon's size doesn't match the megarare's known model, a few times at most.
	 */
	private boolean settled;
	private int tries;
	private static final int MAX_TRIES = 10;
	/** Face count of the full model, and the weapon's run of faces [start, end). */
	private int modelFaces = -1;
	private int start = -1;
	private int end = -1;
	/** The weapon's face colours as measured, to find it again where the model has changed. */
	private int[] weaponColors = new int[0];
	/**
	 * Some animations build the character's model differently (a cast drops or adds faces before
	 * the weapon), which moves the weapon's faces: where they were found for a model of this many
	 * faces, or -1 if not there.
	 */
	private int foundFor = -1;
	private int foundAt = -1;

	@Inject
	WeaponFaceFinder(Client client, SetupStore setupStore)
	{
		this.client = client;
		this.setupStore = setupStore;
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		update();
	}

	/**
	 * The weapon's faces [start, end) in the player's model this frame, or null if unknown. A spell
	 * or swing graphic playing on the player is joined on at the end, which leaves the weapon's
	 * faces where they were; an animation that builds the model differently can move them, and
	 * then they're found again by their colours. A gear change since the measurement makes it
	 * unknown until the next game tick measures again.
	 */
	int[] weaponFaces(Model model, Player player)
	{
		if (!measured || start < 0)
		{
			return null;
		}
		PlayerComposition comp = player.getPlayerComposition();
		if (comp == null || Arrays.hashCode(comp.getEquipmentIds()) != gearSignature)
		{
			return null;
		}
		int faceCount = model.getFaceCount();
		int at = start;
		if (faceCount < end || !sameFaces(model, faceCount, start))
		{
			if (faceCount != foundFor)
			{
				foundFor = faceCount;
				foundAt = search(model, faceCount);
			}
			at = foundAt;
			if (at < 0 || !sameFaces(model, faceCount, at))
			{
				return null;
			}
		}
		block[0] = at;
		block[1] = at + (end - start);
		return block;
	}

	/** The weapon's faces start at face {@code at}: their colours match (every 8th face checked). */
	private boolean sameFaces(Model model, int faceCount, int at)
	{
		int size = weaponColors.length;
		if (size == 0 || at < 0 || at + size > faceCount)
		{
			return false;
		}
		short[] unlit = model.getUnlitFaceColors();
		int[] lit = model.getFaceColors1();
		for (int i = 0; i < size; i += 8)
		{
			if (color(unlit, lit, at + i) != weaponColors[i])
			{
				return false;
			}
		}
		return color(unlit, lit, at + size - 1) == weaponColors[size - 1];
	}

	/** Where the weapon's faces start in this model, by their colours; -1 if they aren't there. */
	private int search(Model model, int faceCount)
	{
		int size = weaponColors.length;
		short[] unlit = model.getUnlitFaceColors();
		int[] lit = model.getFaceColors1();
		for (int at = 0; at + size <= faceCount; at++)
		{
			if (color(unlit, lit, at) != weaponColors[0])
			{
				continue;
			}
			boolean all = true;
			for (int i = 1; i < size && all; i++)
			{
				all = color(unlit, lit, at + i) == weaponColors[i];
			}
			if (all)
			{
				return at;
			}
		}
		return -1;
	}

	private static int color(short[] unlit, int[] lit, int i)
	{
		return unlit != null && i < unlit.length ? unlit[i] & 0xFFFF : lit[i];
	}

	void reset()
	{
		measured = false;
		settled = false;
		tries = 0;
		gearSignature = 0;
		start = -1;
		end = -1;
		modelFaces = -1;
		weaponColors = new int[0];
		foundFor = -1;
	}

	private void update()
	{
		Player player = client.getLocalPlayer();
		PlayerComposition comp = player == null ? null : player.getPlayerComposition();
		if (comp == null)
		{
			return;
		}
		int[] equipment = comp.getEquipmentIds();
		int signature = Arrays.hashCode(equipment);
		if (measured && signature == gearSignature && settled)
		{
			return;
		}
		if (signature != gearSignature)
		{
			tries = 0;
		}
		gearSignature = signature;
		measured = true;
		tries++;
		// unless it measures right below, try again next tick (a few times at most)
		settled = tries >= MAX_TRIES;
		start = -1;
		end = -1;
		modelFaces = -1;

		int slot = KitType.WEAPON.getIndex();
		int weapon = equipment[slot];
		// only a megarare's faces are ever needed: other weapons never rebuild the character
		WeaponSetup setup = weapon < PlayerComposition.ITEM_OFFSET ? null : setupStore.find(weapon - PlayerComposition.ITEM_OFFSET);
		if (setup == null)
		{
			settled = true;
			return;
		}
		int expected = expectedFaces(setup);

		Model with = player.getModel();
		if (with == null)
		{
			return;
		}
		int facesWith = with.getFaceCount();
		int[] indicesWith = Arrays.copyOf(with.getFaceIndices1(), facesWith);
		int[] colorsWith = faceColors(with, facesWith);

		// the same model without the weapon; always put the weapon back
		Model without;
		equipment[slot] = 0;
		comp.setHash();
		try
		{
			without = player.getModel();
		}
		finally
		{
			equipment[slot] = weapon;
			comp.setHash();
		}
		if (without == null)
		{
			return;
		}
		int facesWithout = without.getFaceCount();
		int weaponFaces = facesWith - facesWithout;
		if (weaponFaces <= 0)
		{
			return;
		}
		int[] indicesWithout = without.getFaceIndices1();
		int[] colorsWithout = faceColors(without, facesWithout);

		// everything before the weapon is identical; the first difference is where it starts
		int s = 0;
		while (s < facesWithout && indicesWith[s] == indicesWithout[s] && colorsWith[s] == colorsWithout[s])
		{
			s++;
		}
		start = s;
		end = s + weaponFaces;
		modelFaces = facesWith;
		weaponColors = Arrays.copyOfRange(colorsWith, start, end);
		foundFor = -1;
		settled = expected <= 0 || weaponFaces == expected || tries >= MAX_TRIES;
	}

	/** The face count of a megarare's own model as held, from its built-in face picks; 0 if unknown. */
	private static int expectedFaces(WeaponSetup s)
	{
		if (s.glowFacesOf > 0)
		{
			return s.glowFacesOf;
		}
		return s.trailFacesOf > 0 ? s.trailFacesOf : s.sparkFacesOf;
	}

	private static int[] faceColors(Model model, int faces)
	{
		short[] unlit = model.getUnlitFaceColors();
		int[] lit = model.getFaceColors1();
		int[] out = new int[faces];
		for (int i = 0; i < faces; i++)
		{
			out[i] = unlit != null && i < unlit.length ? unlit[i] & 0xFFFF : lit[i];
		}
		return out;
	}
}
