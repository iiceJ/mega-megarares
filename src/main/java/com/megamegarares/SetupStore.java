package com.megamegarares;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.config.ConfigManager;

/** All weapon setups, saved as one JSON value in this plugin's RuneLite settings. */
@Slf4j
@Singleton
class SetupStore
{
	static final String GROUP = "weaponparticles";
	static final String SCYTHE_GROUP = "scythe";
	private static final String KEY = "setups";

	private final ConfigManager configManager;
	private final Gson gson;
	private final List<WeaponSetup> setups = new CopyOnWriteArrayList<>();

	@Inject
	SetupStore(ConfigManager configManager, Gson gson)
	{
		this.configManager = configManager;
		this.gson = gson;
	}

	void load()
	{
		setups.clear();
		String json = configManager.getConfiguration(GROUP, KEY);
		if (json != null)
		{
			try
			{
				List<WeaponSetup> loaded = gson.fromJson(json, new TypeToken<List<WeaponSetup>>()
				{
				}.getType());
				if (loaded != null)
				{
					setups.addAll(loaded);
					linkBuiltIns();
					return;
				}
			}
			catch (JsonParseException e)
			{
				log.warn("Couldn't read saved weapon setups, starting from the built-in ones", e);
			}
		}
		setups.addAll(builtIns());
	}

	/**
	 * Brings saved setups up to date with this version's built-ins: what isn't a player setting
	 * (item ids, versions, which parts trail and spark) always comes from the built-in, a
	 * megarare whose built-in look changed gets the new look, and new ones are added.
	 */
	private void linkBuiltIns()
	{
		boolean added = false;
		for (WeaponSetup builtIn : builtIns())
		{
			WeaponSetup saved = find(builtIn.itemIds.get(0));
			if (saved != null && saved.look < builtIn.look)
			{
				// this megarare got a new built-in look since the save
				setups.set(setups.indexOf(saved), builtIn);
				added = true;
			}
			else if (saved != null)
			{
				saved.builtInKey = builtIn.builtInKey;
				saved.itemIds = new ArrayList<>(builtIn.itemIds);
				saved.versionGroup = builtIn.versionGroup;
				saved.versionName = builtIn.versionName;
				saved.viewAngle = builtIn.viewAngle;
				// which part the trail follows isn't a player setting: always the built-in one
				saved.trailFaces = builtIn.trailFaces;
				saved.trailFacesOf = builtIn.trailFacesOf;
				saved.swingSparkShare = builtIn.swingSparkShare;
				saved.hitSparksAtContact = builtIn.hitSparksAtContact;
				saved.sparkFaces = builtIn.sparkFaces;
				saved.sparkFacesOf = builtIn.sparkFacesOf;
				// saves from before the weapon burst had its own amount and size
				if (saved.shotSparkAmount < 0)
				{
					saved.shotSparkAmount = builtIn.shotSparkAmount;
				}
				if (saved.shotSparkSize < 0)
				{
					saved.shotSparkSize = builtIn.shotSparkSize;
				}
			}
			else
			{
				// a megarare (or ornament kit) this save doesn't have yet
				setups.add(builtIn);
				added = true;
			}
		}
		// only megarares are supported
		boolean dropped = setups.removeIf(s -> s.builtInKey == null);
		if (added || dropped)
		{
			save();
		}
	}

	/** Whether this megarare's effects are on: its switch lives in the plugin settings. */
	boolean isOn(WeaponSetup s)
	{
		String value = configManager.getConfiguration(GROUP, s.builtInKey);
		return value == null || Boolean.parseBoolean(value);
	}

	void setOn(WeaponSetup s, boolean on)
	{
		configManager.setConfiguration(GROUP, s.builtInKey, on);
	}

	void save()
	{
		configManager.setConfiguration(GROUP, KEY, gson.toJson(new ArrayList<>(setups)));
	}

	List<WeaponSetup> all()
	{
		return setups;
	}

	/** The setup for this weapon, or null if there is none. */
	WeaponSetup find(int itemId)
	{
		for (WeaponSetup s : setups)
		{
			if (s.itemIds.contains(itemId))
			{
				return s;
			}
		}
		return null;
	}

	/**
	 * Puts every megarare (each Scythe kit too) back to its default look, in place. The on/off
	 * switches live in the plugin settings and stay as they are.
	 */
	void resetBuiltIns()
	{
		for (WeaponSetup builtIn : builtIns())
		{
			WeaponSetup old = sameBuiltIn(builtIn);
			if (old == null)
			{
				setups.add(builtIn);
			}
			else
			{
				setups.set(setups.indexOf(old), builtIn);
			}
		}
		save();
	}

	/** The saved setup for the same megarare (and Scythe kit) as {@code s}, or null. */
	WeaponSetup sameBuiltIn(WeaponSetup s)
	{
		if (s == null || s.builtInKey == null)
		{
			return null;
		}
		for (WeaponSetup saved : setups)
		{
			if (s.builtInKey.equals(saved.builtInKey) && java.util.Objects.equals(s.versionName, saved.versionName))
			{
				return saved;
			}
		}
		return null;
	}

	/** The megarares the plugin starts with. The Obligator is the tuned reference look. */
	static List<WeaponSetup> builtIns()
	{
		List<WeaponSetup> list = new ArrayList<>();
		// charged versions only (uncharged ones show no effects); the first id is the one the
		// 3D window builds, so it's always the plain charged weapon
		list.add(builtIn(MegaMegararesConfig.OBLIGATOR, WeaponSetup.of("Obligator", ItemID.OBLIGATOR)));
		// the Scythe's ornament kits recolour it, so each version has its own look
		list.add(scytheLook(upright(version(builtIn(MegaMegararesConfig.SCYTHE, WeaponSetup.of("Scythe of Vitur",
			ItemID.SCYTHE_OF_VITUR, ItemID.DEADMAN_BLIGHTED_SCYTHE_OF_VITUR)), SCYTHE_GROUP, "Normal"))));
		list.add(holyScytheLook(upright(version(builtIn(MegaMegararesConfig.SCYTHE, WeaponSetup.of("Scythe of Vitur",
			ItemID.SCYTHE_OF_VITUR_OR)), SCYTHE_GROUP, "Holy"))));
		list.add(sanguineScytheLook(upright(version(builtIn(MegaMegararesConfig.SCYTHE, WeaponSetup.of("Scythe of Vitur",
			ItemID.SCYTHE_OF_VITUR_BL)), SCYTHE_GROUP, "Sanguine"))));
		list.add(twistedBowLook(upright(builtIn(MegaMegararesConfig.TWISTED_BOW, WeaponSetup.of("Twisted bow",
			ItemID.TWISTED_BOW, ItemID.DEADMAN_BLIGHTED_TWISTED_BOW)))));
		list.add(shadowLook(upright(builtIn(MegaMegararesConfig.SHADOW, WeaponSetup.of("Tumeken's shadow",
			ItemID.TUMEKENS_SHADOW, ItemID.DEADMAN_BLIGHTED_TUMEKENS_SHADOW)))));
		return list;
	}

	/**
	 * The plain Scythe's built-in look (tuned in game, 2026-12-04): blood red, small slow embers and
	 * sparks, inner glow on, and the blade edge, lamp bottle and shaft stripes picked as glowing.
	 */
	private static WeaponSetup scytheLook(WeaponSetup s)
	{
		s.color = ParticleStyle.BLOOD;
		s.customColor = 0xFFCD1414;
		s.embers = true;
		s.emberStyle = EmberDesign.CINDERS;
		s.emberSize = 50;
		s.emberSpeed = 50;
		s.emberLifespan = 100;
		s.emberAmount = 50;
		s.sparks = true;
		s.sparkAmount = 70;
		s.sparkSize = 50;
		s.innerGlow = true;
		s.innerGlowStrength = 100;
		s.halo = true;
		s.haloSize = 100;
		s.glowStrength = 100;
		s.trail = true;
		s.trailStyle = TrailStyle.SOFT;
		s.trailLength = 300;
		s.groupHue = 1;
		s.groupSaturation = 2;
		s.groupGrey = 10;
		s.groupColoured = 24;
		// glowing faces as first-last runs, positions within the Scythe's own 788 faces
		s.glowFaces = faces(
			15, 35, 41, 48, 56, 61, 79, 84, 120, 123, 167, 167, 301, 304, 310, 311, 332, 333, 341, 344,
			358, 365, 373, 377, 380, 381, 390, 391, 397, 399, 402, 405, 411, 415, 418, 420, 443, 445,
			447, 450, 453, 455, 457, 468, 510, 515, 597, 603, 605, 637, 766, 781, 783, 787
		);
		s.glowFacesOf = 788;
		// the trail follows the blade (66 faces)
		s.trailFaces = faces(
			275, 275, 285, 286, 296, 296, 309, 314, 328, 334, 338, 366, 768, 787
		);
		s.trailFacesOf = 788;
		// the blade swings round behind you first: a few sparks as it comes round in front, most
		// of them in the burst on the hit
		s.swingSparkShare = 25;
		// the hit's burst is where the blade meets the enemy, straight in front of you
		s.hitSparksAtContact = true;
		return s;
	}

	/**
	 * The Holy Scythe's built-in look: the plain Scythe's parts and gentle amounts, in gold and
	 * white light. Fireflies drift like motes of light instead of falling cinders; the inner
	 * glow is near-white so the parts look lit from within, the halo is the theme's gold, and
	 * sparks and trail are pale gold. It has its own model (688 faces): the gold accents glow,
	 * i.e. the star symbol and its ring frame, the gold edge of the blade and the caps on the
	 * shaft. The translucent blue ring is the game's own light and is left as it is.
	 */
	private static WeaponSetup holyScytheLook(WeaponSetup s)
	{
		scytheLook(s);
		s.color = ParticleStyle.HOLY;
		s.customColor = 0xFFFFC83C;
		s.emberStyle = EmberDesign.FIREFLIES;
		s.innerGlowColor = 0xFFFFF0C8;
		s.sparkColor = 0xFFFFF6DC;
		s.trailColor = 0xFFFFE391;
		s.glowFaces = faces(
			372, 372, 376, 380, 389, 391, 393, 412, 438, 462, 467, 476, 487, 493, 505, 507, 511, 522,
			529, 535, 540, 543, 555, 557, 564, 572, 577, 581, 598, 601, 605, 617, 619, 630, 632, 637,
			640, 644, 657, 667, 672, 673, 684, 687
		);
		s.glowFacesOf = 688;
		// the trail follows the blade: the white blade and its gold edge (78 faces)
		s.trailFaces = faces(
			405, 408, 462, 466, 507, 511, 514, 515, 517, 517, 522, 531, 570, 570, 572, 577, 582, 610,
			631, 634, 638, 642, 653, 656, 668, 669
		);
		s.trailFacesOf = 688;
		return s;
	}

	/**
	 * The Sanguine kit, built from the Normal Scythe's look: every red part glows (blade on both
	 * sides, hook tip, gem, crystal spikes, and its own heel spikes and edge), in a deeper crimson
	 * that drips blood instead of throwing cinders.
	 */
	private static WeaponSetup sanguineScytheLook(WeaponSetup s)
	{
		scytheLook(s);
		s.color = ParticleStyle.CUSTOM;
		s.customColor = 0xFFB3122E;
		s.emberStyle = EmberDesign.DRIPS;
		s.innerGlowColor = 0xFFFF4A4A;
		s.sparkColor = 0xFFFF7A6E;
		s.trailColor = 0xFFB01026;
		// the red faces, positions within the Sanguine Scythe's own 862 faces (228 faces)
		s.glowFaces = faces(
			65, 77, 82, 88, 95, 100, 113, 124, 147, 151, 174, 175, 241, 243, 245, 247, 256, 264,
			268, 272, 286, 288, 298, 300, 313, 317, 331, 344, 351, 356, 374, 376, 380, 390, 425, 434,
			442, 443, 445, 446, 449, 449, 451, 452, 454, 472, 572, 574, 606, 607, 625, 631, 638, 641,
			692, 706, 710, 737, 771, 775, 780, 797
		);
		s.glowFacesOf = 862;
		// the trail follows the blade (72 faces)
		s.trailFaces = faces(
			244, 274, 287, 289, 291, 292, 296, 299, 313, 323, 328, 344, 442, 443, 451, 452
		);
		s.trailFacesOf = 862;
		return s;
	}

	/**
	 * The Twisted bow (2026-12-04): acid lime from its own green spike tips. The tips and the pale
	 * strip along the inside of the limbs glow, with slow wisps. A bow hardly swings, so its sparks fly
	 * where the arrows hit, and the trail is on the arrows (and on the bow while you move).
	 */
	private static WeaponSetup twistedBowLook(WeaponSetup s)
	{
		s.look = 3;
		s.color = ParticleStyle.CUSTOM;
		s.customColor = 0xFF9BDC1E;
		s.embers = true;
		s.emberStyle = EmberDesign.WISPS;
		s.emberSize = 50;
		s.emberSpeed = 50;
		s.emberAmount = 50;
		// a bow or staff hardly swings: its sparks fly as it shoots and where the shots hit
		s.sparks = true;
		s.maxHitsOnly = false;
		s.innerGlow = true;
		s.innerGlowColor = 0xFFD8FF70;
		// the trail is on the arrows, and on the bow while you move
		s.trail = true;
		s.trailWhileMoving = true;
		s.trailColor = 0xFFB4EB3C;
		s.trailLength = 250;
		s.shotTrail = true;
		// the spike tips and the pale strip, positions within the bow's own 380 faces (74 faces)
		s.glowFaces = faces(
			49, 51, 82, 82, 102, 103, 112, 120, 135, 139, 162, 163, 168, 170, 176, 180, 186, 189,
			205, 206, 242, 244, 254, 259, 279, 284, 302, 305, 311, 313, 326, 329, 365, 370, 372, 377
		);
		s.glowFacesOf = 380;
		// shot sparks fly from the middle of the bow, around the handle where the limbs meet
		// (not from the arrow, which sits too far back, and not from the tips)
		s.sparkFaces = faces(0, 5, 10, 13, 45, 47, 68, 69, 190, 198, 209, 211, 308, 309);
		s.sparkFacesOf = 380;
		// sparks only at the target by default; if switched on, the ones off the bow are small and
		// fewer, the bursts at the target stay full size
		s.shotSparks = false;
		s.targetSparks = true;
		s.shotSparkAmount = 50;
		s.shotSparkSize = 30;
		return s;
	}

	/**
	 * Tumeken's shadow (tuned in game, 2026-12-05): Holy gold, every colour following the theme.
	 * The red shaft bands, the crescent, the red bands on the black orb and the floating orb glow
	 * strongly, with a big halo and rising cinders; the gold frame is left as it is. Sparks fly on
	 * every hit; the trail is on the spells (and on the staff while you move).
	 */
	private static WeaponSetup shadowLook(WeaponSetup s)
	{
		s.look = 3;
		s.color = ParticleStyle.HOLY;
		s.customColor = 0xFFFFC83C;
		s.embers = true;
		s.emberStyle = EmberDesign.CINDERS;
		s.emberSize = 75;
		s.emberSpeed = 75;
		s.emberLifespan = 100;
		s.emberAmount = 75;
		// a bow or staff hardly swings: its sparks fly as it shoots and where the shots hit
		s.sparks = true;
		s.maxHitsOnly = false;
		s.sparkAmount = 75;
		s.sparkSize = 75;
		s.innerGlow = true;
		s.innerGlowStrength = 200;
		s.halo = true;
		s.haloSize = 200;
		s.glowStrength = 200;
		// the trail is on the spells, and on the staff while you move
		s.trail = true;
		s.trailStyle = TrailStyle.SOFT;
		s.trailWhileMoving = true;
		s.trailLength = 300;
		s.trailStrength = 100;
		s.shotTrail = true;
		// the red and orange parts, positions within the Shadow's own 604 faces (232 faces)
		s.glowFaces = faces(
			0, 47, 60, 68, 78, 80, 103, 105, 121, 128, 151, 153, 160, 162, 168, 170, 204, 207, 212,
			213, 220, 221, 224, 225, 228, 235, 238, 243, 252, 253, 328, 330, 339, 341, 382, 383, 386,
			407, 422, 425, 443, 445, 456, 458, 465, 468, 477, 482, 488, 491, 518, 531, 537, 542, 544,
			547, 556, 603
		);
		s.glowFacesOf = 604;
		// sparks fly from the black orb with the red bands (below the crescent) as a spell is cast
		s.sparkFaces = faces(48, 80, 103, 134, 151, 153, 160, 170, 181, 181, 204, 207);
		s.sparkFacesOf = 604;
		// sparks off the black orb as it casts and at the target as the spell lands
		s.shotSparks = true;
		s.targetSparks = true;
		s.shotSparkAmount = 75;
		s.shotSparkSize = 75;
		return s;
	}

	/** Face positions from first-last runs: {@code faces(3, 5, 9, 9)} is 3, 4, 5 and 9. */
	private static List<Integer> faces(int... runs)
	{
		List<Integer> out = new ArrayList<>();
		for (int i = 0; i < runs.length; i += 2)
		{
			for (int f = runs[i]; f <= runs[i + 1]; f++)
			{
				out.add(f);
			}
		}
		return out;
	}

	/** The 3D window shows it standing up, leaning slightly right, heavy end (the blade) on top. */
	private static WeaponSetup upright(WeaponSetup setup)
	{
		setup.viewAngle = 75;
		return setup;
	}

	private static WeaponSetup version(WeaponSetup setup, String group, String name)
	{
		setup.versionGroup = group;
		setup.versionName = name;
		return setup;
	}

	/** All versions of a weapon (just the setup itself if it has none), in dropdown order. */
	List<WeaponSetup> versions(WeaponSetup s)
	{
		List<WeaponSetup> out = new ArrayList<>();
		if (s.versionGroup == null)
		{
			out.add(s);
			return out;
		}
		for (WeaponSetup other : setups)
		{
			if (s.versionGroup.equals(other.versionGroup))
			{
				out.add(other);
			}
		}
		return out;
	}

	/**
	 * Moves a weapon's row (with all its versions) so it becomes row number {@code to} in the
	 * list, counting rows as they are before the move.
	 */
	void moveRow(WeaponSetup row, int to)
	{
		List<WeaponSetup> rows = new ArrayList<>();
		for (WeaponSetup s : setups)
		{
			if (isRow(s))
			{
				rows.add(s);
			}
		}
		int from = rows.indexOf(row);
		if (from < 0)
		{
			return;
		}
		rows.remove(from);
		rows.add(Math.max(0, Math.min(rows.size(), from < to ? to - 1 : to)), row);
		List<WeaponSetup> ordered = new ArrayList<>();
		for (WeaponSetup r : rows)
		{
			ordered.addAll(versions(r));
		}
		setups.clear();
		setups.addAll(ordered);
		save();
	}

	/** Whether this setup is shown as the row for its weapon: the first of its versions. */
	boolean isRow(WeaponSetup s)
	{
		return s.versionGroup == null || versions(s).get(0) == s;
	}

	private static WeaponSetup builtIn(String key, WeaponSetup setup)
	{
		setup.builtInKey = key;
		return setup;
	}
}
