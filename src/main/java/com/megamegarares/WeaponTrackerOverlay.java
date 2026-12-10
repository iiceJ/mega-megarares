package com.megamegarares;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.JagexColor;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldArea;
import net.runelite.api.kit.KitType;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

@Singleton
class WeaponTrackerOverlay extends Overlay
{

	// separate limits, so long-lived embers can never crowd out sparks
	private static final int MAX_EMBERS = 1000;
	private static final int MAX_SPARKS = 200;
	/** How big sparks are (thickness, how fast and far they fly, their fall): small, fine sparks. */
	private static final float SPARK_SCALE = 0.4f;
	/** Sparks in a max-hit burst at 100%. */
	private static final int MAX_HIT_SPARKS = 24;
	/** Sparks in a burst where a shot is fired, at 100%: as many as a hit's. */
	private static final int SHOT_SPARKS = 24;
	private static final float EMBERS_PER_SECOND = 45f;
	private static final float SPARKS_PER_PIXEL = 0.06f;
	private static final float MAX_DT = 0.1f;
	private static final float VELOCITY_WINDOW = 0.08f;
	// the trail's bands: widths at scale 1 and how see-through each is
	private static final float[] SOFT_WIDTHS = {16f, 10f, 5f};
	private static final float[] SOFT_ALPHAS = {0.07f, 0.08f, 0.09f};
	private static final float[] SMOKE_WIDTHS = {22f, 14f, 7f};
	private static final float[] SMOKE_ALPHAS = {0.06f, 0.07f, 0.08f};
	private static final float MAX_TRAIL_SCALE = 1.5f;
	private static final Stroke RIBBON_EDGE = new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND);
	// pixels per second at scale 1
	private static final float MAX_INHERIT_SPEED = 350f;
	// how far back along its motion a streak (cinders, sparks, drip tails) reaches, in seconds
	private static final float TAIL_SECONDS = 0.035f;
	private static final float TWO_PI = (float) (Math.PI * 2);

	// The tuned Obligator setup. Every percentage setting is relative to these, so 100% is this
	// look and players tweak around it.
	private static final float BASE_EMBER_AMOUNT = 0.20f;
	private static final float BASE_EMBER_SIZE = 0.70f;
	private static final float BASE_EMBER_SPEED = 0.20f;
	private static final float BASE_EMBER_LIFESPAN = 4.0f;
	private static final float BASE_GLOW_STRENGTH = 0.50f;

	private final Client client;
	private final MegaMegararesConfig config;
	private final Random random = new Random();

	// per-vertex / per-face scratch buffers, grown as needed
	private int[] projX = new int[0];
	private int[] projY = new int[0];
	private float[] depth = new float[0];
	private int[] vertStamp = new int[0];
	private int[] glowFaces = new int[0];
	private int frameStamp;

	// tracked colors = the weapon's own colors + extra - ignored; rebuilt only when one of those changes
	private int cachedWeaponId = -2;
	private Set<Integer> cachedWeaponColors = new HashSet<>();
	// the weapon's colours with the setup's in-game picks applied, kept while the picks don't change
	private Set<Integer> cachedTargets;
	private List<Integer> cachedExtra;
	private List<Integer> cachedIgnore;

	private final SetupStore setupStore;
	private final PickState pick;
	private final WeaponFaceFinder weaponFaceFinder;
	// a pending request for a copy of the held weapon, answered on the next frame it's held
	private volatile WeaponSetup snapshotFor;
	private volatile Consumer<WeaponModel> snapshotCallback;
	// the setup currently drawn with; kept after unequipping so particles in the air fade out in it
	private WeaponSetup active = new WeaponSetup();

	// The trail follows one part: a built-in one (a Scythe's blade) or the biggest glowing piece.
	// Points are relative to the player, so walking leaves no trail and only the weapon's own
	// movement does; "when moving" keeps them in the world instead.
	// Soft, Smoke and Neon follow the part's centre: {x, y, z (game coordinates), age in seconds}
	private final Deque<float[]> trailWorld = new ArrayDeque<>();
	// The ribbon follows the part's two ends (a blade's tip and heel): {tip x, y, z, heel x, y, z, age}
	private final Deque<float[]> ribbonWorld = new ArrayDeque<>();
	// as projected this frame, reused from frame to frame: {screen x, screen y, age} and
	// {tip x, y, heel x, y, age}; only the first trailSize / ribbonSize are this frame's
	private final List<float[]> trail = new ArrayList<>();
	private int trailSize;
	private final List<float[]> ribbon = new ArrayList<>();
	private int ribbonSize;
	private float ribbonMinX;
	private float ribbonMinY;
	private float ribbonMaxX;
	private float ribbonMaxY;
	// the part the trail follows (face numbers), its size, and its two ends (vertex numbers)
	private int[] trailPart = new int[0];
	private float trailReach = 4f;
	private int ribbonTip = -1;
	private int ribbonHeel = -1;
	// what the part was worked out for: worked out again when any of these change
	private int partWeapon = -2;
	private WeaponSetup partSetup;
	private boolean partMoving;
	private boolean partOwn;
	private int partGlowCount;
	private int partFirst;
	private int partLast;
	// where the player stood last frame, to notice teleports
	private float prevBaseX;
	private float prevBaseY;
	private final List<Particle> particles = new ArrayList<>();

	private long lastNanos;
	private float time;
	private float emberDebt;
	private int emberCount;
	private int sparkCount;
	private float sparkDebt;
	// recent weapon positions around the player, in game units, for measuring its speed:
	// {x, height, z, age in seconds}
	private final Deque<float[]> motion = new ArrayDeque<>();
	// scratch arrays for turning that 3D speed into on-screen speed
	private final float[] velX3d = new float[2];
	private final float[] velY3d = new float[2];
	private final float[] velZ3d = new float[2];
	private final int[] velOutX = new int[2];
	private final int[] velOutY = new int[2];
	private float trailSeconds = 0.25f;
	private float intensity = 1f;

	// where the weapon is this frame
	private boolean hasBall;
	private float ballDepth;
	// weapon centre in game coordinates (z grows downwards)
	private float ballWX;
	private float ballWY;
	private float ballWZ;
	// pixels per game unit at the weapon, and the camera's sideways direction on the ground
	private float pixelsPerUnit = 1f;
	private float cameraRightX = 1f;
	private float cameraRightY;
	// screen box of this frame's glowing faces
	private int glowMinX;
	private int glowMinY;
	private int glowMaxX;
	private int glowMaxY;
	// this frame's model and where it stands, so particles can start on a random glowing face
	private float[] frameModelX = new float[0];
	private float[] frameModelY = new float[0];
	private float[] frameModelZ = new float[0];
	private int[] frameF1 = new int[0];
	private int[] frameF2 = new int[0];
	private int[] frameF3 = new int[0];
	private int spawnFaceCount;
	/** Where sparks start: a built-in part (a Scythe's blade) while the model matches, else empty (any glowing face). */
	private int[] sparkPart = new int[0];
	private WeaponSetup sparkPartSetup;
	private int sparkPartStart = -1;
	private int sparkPartFaces = -1;
	/**
	 * This frame's blade faces ahead of you: the first {@link #sparkFrontCount} are also on the
	 * camera's side of your body, the other ones are at the end. And the frame they're for.
	 */
	private int[] sparkFront = new int[0];
	private int sparkFrontCount;
	private int sparkAheadCount;
	private int sparkFrontStamp = -1;
	/**
	 * How far from your middle (ahead of you, or towards the camera, in game units) a face must be
	 * to count as in front of your body: about the torso's half depth.
	 */
	private static final float IN_FRONT = 16f;
	private int frameBaseX;
	private int frameBaseY;
	private int frameBaseZ;
	private float frameRotSin;
	/** How high the weapon's middle is this frame (model y, negative is up). */
	private float frameWeaponY;
	private float frameRotCos = 1f;
	// where the next particle starts (world), and how far below it the ground is (sheet pixels)
	private float spawnWX;
	private float spawnWY;
	private float spawnWZ;
	private float spawnGround;
	// scratch images for blurring the glowing faces into soft light
	private BufferedImage blurImage;
	private float[] blurTmp = new float[0];
	private float[] blurOut = new float[0];
	// scratch buffers for projecting particles and the trail
	private float[] projBufX = new float[0];
	private float[] projBufY = new float[0];
	private float[] projBufZ = new float[0];
	private int[] projOutX = new int[0];
	private int[] projOutY = new int[0];
	// weapon centre in model space and the reach of its own parts, in game units
	// faces that belong to the weapon itself (stamped with frameStamp), and scratch arrays for finding them
	private int[] ownStamp = new int[0];
	// splitting the model into pieces (corners joined by faces) and scoring each piece
	private int[] piece = new int[0];
	private int[] pieceFaces = new int[0];
	private int[] pieceExact = new int[0];
	private int[] pieceFamily = new int[0];
	private int[] pieceFirst = new int[0];
	private boolean[] pieceChosen = new boolean[0];
	// faces picked in the 3D window, as a mask over the current model
	private boolean[] faceGlow = new boolean[0];

	// effects are drawn here first, so the body in front of the weapon can be cut out
	private BufferedImage layer;

	private final Line2D.Float line = new Line2D.Float();
	private final Path2D.Float path = new Path2D.Float();
	private final Polygon triangle = new Polygon();

	private final EmberFx emberFx;
	private final ShotTrails shotTrails = new ShotTrails();
	/** Targets of your max hits since the last frame. */
	private final List<Actor> maxHits = new ArrayList<>();
	/** How many arrows or spells you fired since the last frame, and where from: {x, y, height}. */
	private int launches;
	private final float[][] shotFrom = new float[4][3];
	/** This frame's glowing faces are the weapon's own picked faces (not guessed by colour). */
	private boolean glowByFace;
	/** Hits on the blade while it was still behind you: their sparks wait until it comes round. */
	private int heldHits;
	private float heldSince;
	/** How long a hit's sparks wait for the blade to come round in front, in seconds. */
	private static final float HOLD_HIT = 0.6f;
	private final Bands bands = new Bands();
	private final LayerPainter painter = new LayerPainter();
	// position and size of this frame's effect layer
	private int layerX;
	private int layerY;
	private int layerW;
	private int layerH;
	// working data for the glow
	private float blurPeak;
	private int[] stretchX0 = new int[0];
	private int[] stretchX1 = new int[0];
	private float[] stretchFx = new float[0];
	private float[] stretchA = new float[0];
	private float[] stretchB = new float[0];
	private int[] rowFirst = new int[0];
	private int[] rowLast = new int[0];
	private final int[] stretchColor = new int[256];

	@Inject
	WeaponTrackerOverlay(Client client, MegaMegararesConfig config, SetupStore setupStore, PickState pick,
		WeaponFaceFinder weaponFaceFinder)
	{
		this.client = client;
		this.config = config;
		this.setupStore = setupStore;
		this.pick = pick;
		this.weaponFaceFinder = weaponFaceFinder;
		this.emberFx = new EmberFx(random, painter);
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	/**
	 * Asks for a copy of this weapon exactly as your character holds it, made from the same faces
	 * the effects use. The callback runs on the client thread on the next frame the weapon is held
	 * (with null if it couldn't be found); if it isn't held, it never runs.
	 */
	void requestHeldModel(WeaponSetup setup, Consumer<WeaponModel> callback)
	{
		snapshotCallback = callback;
		snapshotFor = setup;
	}

	void reset()
	{
		cachedWeaponId = -2;
		cachedWeaponColors = new HashSet<>();
		cachedTargets = null;
		clearTrails();
		shotTrails.clear();
		maxHits.clear();
		heldHits = 0;
		launches = 0;
		particles.clear();
		lastNanos = 0;
		motion.clear();
		hasBall = false;
		emberDebt = 0;
		sparkDebt = 0;
		layer = null;
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		long now = System.nanoTime();
		float dt = lastNanos == 0 ? 0.016f : Math.min((now - lastNanos) / 1e9f, MAX_DT);
		lastNanos = now;
		// only drives flicker and pulse; wrapping keeps float precision over long sessions
		time = (time + dt) % 1000f;
		for (float[] p : trailWorld)
		{
			p[3] += dt;
		}
		for (float[] r : ribbonWorld)
		{
			r[6] += dt;
		}
		for (float[] p : motion)
		{
			p[3] += dt;
		}

		Player player = client.getLocalPlayer();
		if (player == null)
		{
			return null;
		}
		// not final: drawing your shots' glow below overwrites it (see there)
		Model model = player.getModel();
		LocalPoint lp = player.getLocalLocation();
		WorldView wv = player.getWorldView();
		if (model == null || lp == null || wv == null)
		{
			return null;
		}

		int weaponId = equippedWeaponId(player);
		WeaponSetup setup = setupStore.find(weaponId);
		if (setup != null)
		{
			active = setup;
		}
		Set<Integer> targets = setup != null && switchedOn(setup) ? targetColors(weaponId, setup) : Collections.emptySet();
		boolean picking = pick.isPicking(setup);
		// the 3D picking window asked for a copy of the weapon as held
		Consumer<WeaponModel> snapshot = setup != null && snapshotFor == setup ? snapshotCallback : null;
		if (!picking)
		{
			pick.hoveredColor = -1;
		}

		// your arrows or spells: part of the trail, drawn on their own whatever the weapon shows
		WeaponSetup shooter = setup != null && setup.shots() != null && switchedOn(setup) ? setup : null;
		boolean shotTrailsOn = shooter != null && shooter.trail && shooter.shotTrail;
		shotTrails.update(client, player, shooter, shotTrailsOn, shooter == null ? null : shotColors(shooter), dt);
		if (shotTrails.draw(g, client, wv))
		{
			// The shots' glow asked the game for their models, and the game builds every model into
			// the same scratch copy: the character's model fetched above now holds the arrow or spell
			// (all glows went out while a shot flew). Fetch it again.
			model = player.getModel();
			if (model == null)
			{
				return null;
			}
		}
		if (shooter != null && shooter.sparks && shooter.shotSparks)
		{
			for (int i = 0; i < shotTrails.launches() && launches < shotFrom.length; i++)
			{
				System.arraycopy(shotTrails.launchPoint(i), 0, shotFrom[launches], 0, 3);
				launches++;
			}
		}

		// Only a held megarare that's on (or picking, or the 3D window's copy) needs the player's
		// model looked at. Otherwise there's nothing to measure: just let what's still in the air
		// fade out, and with nothing left, do nothing at all.
		boolean needModel = !targets.isEmpty() || picking || snapshot != null;
		if (!needModel && particles.isEmpty() && ribbonWorld.isEmpty() && trailWorld.isEmpty())
		{
			hasBall = false;
			motion.clear();
			maxHits.clear();
			heldHits = 0;
			launches = 0;
			return null;
		}

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		int vertexCount = model.getVerticesCount();
		int faceCount = model.getFaceCount();
		int[] f1 = model.getFaceIndices1();
		int[] f2 = model.getFaceIndices2();
		int[] f3 = model.getFaceIndices3();
		short[] unlit = model.getUnlitFaceColors();
		int[] lit = model.getFaceColors1();
		int[] lit3 = model.getFaceColors3();
		int orientation = player.getCurrentOrientation();
		int z = Perspective.getFootprintTileHeight(client, lp, wv.getPlane(), player.getFootprintSize())
			- player.getAnimationHeightOffset();
		float[] modelX = model.getVerticesX();
		float[] modelY = model.getVerticesY();
		float[] modelZ = model.getVerticesZ();

		// the weapon's own faces [start, end), measured by WeaponFaceFinder
		int[] block = null;
		boolean byFace = false;
		int glowCount = 0;
		double modelSumX = 0;
		double modelSumY = 0;
		double modelSumZ = 0;
		double depthSum = 0;
		int n = 0;
		int minX = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;
		frameStamp++;

		if (needModel)
		{
			if (projX.length < vertexCount)
			{
				projX = new int[vertexCount];
				projY = new int[vertexCount];
				depth = new float[vertexCount];
				vertStamp = new int[vertexCount];
			}
			Perspective.modelToCanvas(client, wv, vertexCount, lp.getX(), lp.getY(), z, orientation,
				modelX, modelZ, modelY, projX, projY);
			if (glowFaces.length < faceCount)
			{
				glowFaces = new int[faceCount];
			}
			// effects always hide behind the parts of the body that are in front of the weapon
			computeDepths(model, orientation, vertexCount);

			// find the weapon itself first, so only its own faces can glow (not clothes in similar colours)
			block = weaponFaceFinder.weaponFaces(model, player);
			// while picking, the whole weapon is found from all its colours, even parts switched off
			findOwnFaces(block, faceCount, vertexCount, f1, f2, f3,
				picking || snapshot != null ? pickSeeds(weaponId, setup) : targets, unlit, lit, lit3);

			// faces picked in the 3D window: exactly those glow, while the weapon's model still matches
			// (the picks are positions within the weapon's own faces)
			byFace = setup != null && setup.facePicked() && !targets.isEmpty() && block != null
				&& block[1] - block[0] == setup.glowFacesOf;
			if (faceGlow.length < faceCount)
			{
				faceGlow = new boolean[faceCount];
			}
			if (byFace)
			{
				Arrays.fill(faceGlow, 0, faceCount, false);
				for (int rel : setup.glowFaces)
				{
					int index = block[0] + rel;
					if (index >= 0 && index < faceCount)
					{
						faceGlow[index] = true;
					}
				}
			}

			// the weapon's glowing faces and vertices (only the weapon's own faces can glow)
			for (int i = 0; i < faceCount; i++)
			{
				if (ownStamp[i] != frameStamp || (lit3 != null && lit3[i] == -2)
					|| !(byFace ? faceGlow[i] : targets.contains(faceColor(i, unlit, lit))))
				{
					continue;
				}
				int a = f1[i];
				int b = f2[i];
				int c = f3[i];
				if (projY[a] != Integer.MIN_VALUE && projY[b] != Integer.MIN_VALUE && projY[c] != Integer.MIN_VALUE)
				{
					glowFaces[glowCount++] = i;
				}
				for (int corner = 0; corner < 3; corner++)
				{
					int v = corner == 0 ? a : corner == 1 ? b : c;
					if (vertStamp[v] == frameStamp || projY[v] == Integer.MIN_VALUE)
					{
						continue;
					}
					vertStamp[v] = frameStamp;
					modelSumX += modelX[v];
					modelSumY += modelY[v];
					modelSumZ += modelZ[v];
					depthSum += depth[v];
					n++;
					minX = Math.min(minX, projX[v]);
					maxX = Math.max(maxX, projX[v]);
					minY = Math.min(minY, projY[v]);
					maxY = Math.max(maxY, projY[v]);
				}
			}

			if (snapshot != null)
			{
				snapshotFor = null;
				snapshotCallback = null;
				boolean[] own = new boolean[faceCount];
				boolean any = false;
				for (int i = 0; i < faceCount; i++)
				{
					own[i] = ownStamp[i] == frameStamp;
					any |= own[i];
				}
				snapshot.accept(any ? WeaponModel.copy(model, own) : null);
			}
		}

		Palette style = active.palette();
		// Effect intensity (plugin settings) turns everything up or down on top of the weapon's own look
		intensity = intensityOf(active);
		float density = active.emberAmount / 100f * BASE_EMBER_AMOUNT * intensity;
		// the halo and the inner glow each scale this by their own strength setting
		float glowMul = BASE_GLOW_STRENGTH * intensity;
		// pulses between 60% and 100%, or stays at 80% when pulsing is off
		float pulse = config.pulsingGlow() ? 0.8f + 0.2f * (float) Math.sin(time * TWO_PI * 0.7f) : 0.8f;

		hasBall = n > 0;
		if (hasBall)
		{
			float radius = Math.max(4f, Math.max(maxX - minX, maxY - minY) / 2f);
			float scale = partScale(radius);
			ballDepth = (float) (depthSum / n);
			glowMinX = minX;
			glowMinY = minY;
			glowMaxX = maxX;
			glowMaxY = maxY;

			// the weapon's centre in model space
			float ballMX = (float) (modelSumX / n);
			float ballMY = (float) (modelSumY / n);
			float ballMZ = (float) (modelSumZ / n);

			// The game moves the weapon in steps between animation frames while we draw up to
			// ~200 times a second, so a frame-to-frame speed spikes wildly. Measure over a
			// short window instead, and cap what the particles can inherit.
			// The swing is measured in the game's 3D space around the player (turned the way the
			// player faces), so walking, zooming and turning the camera add nothing. Only then is
			// it turned into on-screen motion with the current camera.
			float rotSin = Perspective.SINE[orientation] / 65536f;
			float rotCos = Perspective.COSINE[orientation] / 65536f;
			float wx = ballMX * rotCos + ballMZ * rotSin;
			float wz = ballMZ * rotCos - ballMX * rotSin;
			float wy = ballMY;
			frameModelX = modelX;
			frameModelY = modelY;
			frameModelZ = modelZ;
			frameF1 = f1;
			frameF2 = f2;
			frameF3 = f3;
			spawnFaceCount = glowCount;
			glowByFace = byFace;
			findSparkPart(block, faceCount);
			frameBaseX = lp.getX();
			frameBaseY = lp.getY();
			frameBaseZ = z;
			frameRotSin = rotSin;
			frameRotCos = rotCos;
			frameWeaponY = ballMY;

			// where the weapon is in the world, and how big one game unit looks there right now
			ballWX = lp.getX() + wx;
			ballWY = lp.getY() + wz;
			ballWZ = z + wy;
			float yaw = client.getCameraFpYaw();
			cameraRightX = (float) Math.cos(yaw);
			cameraRightY = (float) Math.sin(yaw);
			velX3d[0] = ballWX;
			velY3d[0] = ballWY;
			velZ3d[0] = ballWZ;
			velX3d[1] = ballWX + cameraRightX * 64f;
			velY3d[1] = ballWY + cameraRightY * 64f;
			velZ3d[1] = ballWZ;
			Perspective.modelToCanvas(client, wv, 2, 0, 0, 0, 0, velX3d, velY3d, velZ3d, velOutX, velOutY);
			if (velOutY[0] != Integer.MIN_VALUE && velOutY[1] != Integer.MIN_VALUE)
			{
				float ppu = (float) Math.hypot(velOutX[1] - velOutX[0], velOutY[1] - velOutY[0]) / 64f;
				if (ppu > 0.001f)
				{
					pixelsPerUnit = ppu;
				}
			}

			motion.addFirst(new float[]{wx, wy, wz, 0f});
			while (motion.size() > 1 && motion.peekLast()[3] > VELOCITY_WINDOW)
			{
				motion.removeLast();
			}
			float vx = 0;
			float vy = 0;
			float[] oldest = motion.peekLast();
			if (oldest[3] > 0.01f)
			{
				float age = oldest[3];
				// project the weapon now and where its 3D velocity would carry it in a short step
				final float step = 0.05f;
				velX3d[0] = wx;
				velY3d[0] = wz;
				velZ3d[0] = wy;
				velX3d[1] = wx + (wx - oldest[0]) / age * step;
				velY3d[1] = wz + (wz - oldest[2]) / age * step;
				velZ3d[1] = wy + (wy - oldest[1]) / age * step;
				Perspective.modelToCanvas(client, wv, 2, lp.getX(), lp.getY(), z, 0,
					velX3d, velY3d, velZ3d, velOutX, velOutY);
				if (velOutY[0] != Integer.MIN_VALUE && velOutY[1] != Integer.MIN_VALUE)
				{
					vx = (velOutX[1] - velOutX[0]) / step;
					vy = (velOutY[1] - velOutY[0]) / step;
				}
			}
			float speed = (float) Math.hypot(vx, vy);
			float maxSpeed = MAX_INHERIT_SPEED * scale;
			if (speed > maxSpeed)
			{
				vx *= maxSpeed / speed;
				vy *= maxSpeed / speed;
			}
			recordTrails(weaponId, glowCount, f1, f2, f3, block, faceCount);

			// how far below the weapon the ground is, in sheet pixels (model y is negative upwards)
			float groundBelow = -wy * pixelsPerUnit;
			if (active.embers)
			{
				spawnEmbers(radius, scale, vx, vy, dt, density, groundBelow);
			}
			if (active.sparks && active.swingSparkShare > 0)
			{
				spawnSparks(radius, scale, vx, vy, dt);
			}
			if (active.sparks)
			{
				for (Actor target : maxHits)
				{
					if (active.shots() != null || active.hitSparksAtContact)
					{
						// at the enemy, or where the blade meets it
						spawnHitSparks(target, scale, wv);
					}
					else if (heldHits < 8)
					{
						// off the blade: once it's in front of you
						if (heldHits++ == 0)
						{
							heldSince = time;
						}
					}
				}
				if (heldHits > 0 && (bladeAhead() || time - heldSince > HOLD_HIT))
				{
					for (; heldHits > 0; heldHits--)
					{
						spawnHitSparks(null, scale, wv);
					}
				}
				for (int i = 0; i < launches; i++)
				{
					spawnShotSparks(scale, i, wv);
				}
			}
			launches = 0;
			maxHits.clear();
		}
		else
		{
			// the weapon can't be seen: your shots still spark where they leave it
			if (active.sparks)
			{
				for (int i = 0; i < launches; i++)
				{
					spawnShotSparks(1f, i, wv);
				}
			}
			motion.clear();
			maxHits.clear();
			heldHits = 0;
			launches = 0;
		}

		trailSeconds = active.trailLength / 1000f;
		while (!trailWorld.isEmpty() && (trailWorld.peekLast()[3] > trailSeconds || ribbonStyle()))
		{
			trailWorld.removeLast();
		}
		while (!ribbonWorld.isEmpty() && (ribbonWorld.peekLast()[6] > trailSeconds || !ribbonStyle()))
		{
			ribbonWorld.removeLast();
		}
		updateParticles(dt);
		projectParticles(wv);
		projectTrail(wv);

		drawEffects(g, model, style, glowCount, glowMul * pulse, hasBall);
		if (picking)
		{
			pick.glowing = new HashSet<>(targets);
			drawPick(g, model, faceCount, f1, f2, f3, unlit, lit, lit3, targets, byFace, block == null ? 0 : block[0]);
		}
		return null;
	}

	/**
	 * Distance of each vertex from the camera, up to a constant shared by the whole model.
	 * Mirrors the rotation in Perspective.modelToCanvas; only the order matters here.
	 */
	private void computeDepths(Model model, int orientation, int vertexCount)
	{
		float pitch = client.getCameraFpPitch();
		float yaw = client.getCameraFpYaw();
		float pitchSin = (float) Math.sin(pitch);
		float pitchCos = (float) Math.cos(pitch);
		float yawSin = (float) Math.sin(yaw);
		float yawCos = (float) Math.cos(yaw);
		float rotSin = Perspective.SINE[orientation] / 65536f;
		float rotCos = Perspective.COSINE[orientation] / 65536f;

		float[] vx = model.getVerticesX();
		float[] vy = model.getVerticesY();
		float[] vz = model.getVerticesZ();
		for (int v = 0; v < vertexCount; v++)
		{
			// same axis order as modelToCanvas(x = X, y = Z, z = Y)
			float x = vx[v];
			float y = vz[v];
			float h = vy[v];
			if (orientation != 0)
			{
				float x0 = x;
				x = x0 * rotCos + y * rotSin;
				y = y * rotCos - x0 * rotSin;
			}
			float y1 = y * yawCos - x * yawSin;
			depth[v] = y1 * pitchCos + h * pitchSin;
		}
	}

	private void drawEffects(Graphics2D g, Model model, Palette style, int glowCount, float strength, boolean occlude)
	{
		boolean halo = hasBall && active.halo && glowCount > 0;
		boolean inner = hasBall && active.innerGlow && glowCount > 0;
		boolean showTrail = active.trail && (ribbonStyle() ? ribbonSize > 1 : trailSize > 1);
		if (!halo && !inner && !showTrail && particles.isEmpty())
		{
			return;
		}

		// bounding box of everything we are about to draw
		float x0 = Float.MAX_VALUE;
		float y0 = Float.MAX_VALUE;
		float x1 = -Float.MAX_VALUE;
		float y1 = -Float.MAX_VALUE;
		if (halo || inner)
		{
			// the soft light spreads out around the glowing faces
			float pad = Math.max(halo ? haloBlur() : 0f, inner ? innerBlur() : 0f) * 2f + 4f;
			x0 = glowMinX - pad;
			y0 = glowMinY - pad;
			x1 = glowMaxX + pad;
			y1 = glowMaxY + pad;
		}
		float trailScale = trailScale();
		if (showTrail && ribbonStyle())
		{
			x0 = Math.min(x0, ribbonMinX - 3f);
			y0 = Math.min(y0, ribbonMinY - 3f);
			x1 = Math.max(x1, ribbonMaxX + 3f);
			y1 = Math.max(y1, ribbonMaxY + 3f);
		}
		else if (showTrail)
		{
			// half the widest line the style draws
			float pad = trailHalfWidth(trailScale) + 2f;
			for (int i = 0; i < trailSize; i++)
			{
				float[] p = trail.get(i);
				x0 = Math.min(x0, p[0] - pad);
				y0 = Math.min(y0, p[1] - pad);
				x1 = Math.max(x1, p[0] + pad);
				y1 = Math.max(y1, p[1] + pad);
			}
		}
		for (Particle p : particles)
		{
			if (!p.visible)
			{
				continue;
			}
			float pad = p.design != null
				? emberFx.extent(p)
				: p.ds * 3f + 2f + Math.abs(p.tx - p.sx) + Math.abs(p.ty - p.sy);
			x0 = Math.min(x0, p.sx - pad);
			y0 = Math.min(y0, p.sy - pad);
			x1 = Math.max(x1, p.sx + pad);
			y1 = Math.max(y1, p.sy + pad);
		}

		// keep it inside the game view
		int vx0 = client.getViewportXOffset();
		int vy0 = client.getViewportYOffset();
		int bx = Math.max(vx0, (int) Math.floor(x0));
		int by = Math.max(vy0, (int) Math.floor(y0));
		int bx1 = Math.min(vx0 + client.getViewportWidth(), (int) Math.ceil(x1));
		int by1 = Math.min(vy0 + client.getViewportHeight(), (int) Math.ceil(y1));
		int w = bx1 - bx;
		int h = by1 - by;
		if (w <= 0 || h <= 0)
		{
			return;
		}

		if (layer == null || layer.getWidth() < w || layer.getHeight() < h)
		{
			int lw = Math.max(w, layer == null ? 0 : layer.getWidth());
			int lh = Math.max(h, layer == null ? 0 : layer.getHeight());
			layer = new BufferedImage(lw, lh, BufferedImage.TYPE_INT_ARGB_PRE);
		}

		layerX = bx;
		layerY = by;
		layerW = w;
		layerH = h;
		Graphics2D lg = layer.createGraphics();
		try
		{
			lg.setComposite(AlphaComposite.Clear);
			lg.fillRect(0, 0, w, h);
			lg.setComposite(AlphaComposite.SrcOver);
			lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			lg.translate(-bx, -by);

			if (halo)
			{
				drawHalo(style, glowCount, model.getFaceIndices1(), model.getFaceIndices2(), model.getFaceIndices3(),
					strength * active.glowStrength / 100f);
			}
			if (inner)
			{
				drawInnerGlow(style, glowCount, model.getFaceIndices1(), model.getFaceIndices2(), model.getFaceIndices3(),
					strength * active.innerGlowStrength / 100f);
			}
			if (showTrail)
			{
				Palette trailColors = (active.trailColor != null ? Palette.fromColor(WeaponSetup.argb(active.trailColor)) : style).faded(intensity);
				drawTrail(lg, trailColors, trailScale);
			}
			painter.begin(((DataBufferInt) layer.getRaster().getDataBuffer()).getData(), layer.getWidth(), bx, by, w, h);
			drawParticles(lg, style);

			if (occlude)
			{
				eraseBodyInFront(model, bx, by, bx1, by1, ballDepth);
			}
		}
		finally
		{
			lg.dispose();
		}

		g.drawImage(layer, bx, by, bx1, by1, 0, 0, w, h, null);
	}

	/**
	 * Cuts every non-weapon face of the player that is closer to the camera than the weapon
	 * out of the effect layer, so the weapon's glow hides behind the body like the weapon does.
	 */
	private void eraseBodyInFront(Model model, int bx, int by, int bx1, int by1, float depthLimit)
	{
		int[] f1 = model.getFaceIndices1();
		int[] f2 = model.getFaceIndices2();
		int[] f3 = model.getFaceIndices3();
		int[] lit3 = model.getFaceColors3();
		int faceCount = model.getFaceCount();

		// clear the body's faces from the layer, without smoothing so no seams show between them
		int[] px = ((DataBufferInt) layer.getRaster().getDataBuffer()).getData();
		int stride = layer.getWidth();
		int w = bx1 - bx;
		int h = by1 - by;
		byte[] see = model.getFaceTransparencies();
		for (int i = 0; i < faceCount; i++)
		{
			// the weapon's own gems, metal and spikes never hide its glow
			if (ownStamp[i] == frameStamp || (lit3 != null && lit3[i] == -2))
			{
				continue;
			}
			int a = f1[i];
			int b = f2[i];
			int c = f3[i];
			if (projY[a] == Integer.MIN_VALUE || projY[b] == Integer.MIN_VALUE || projY[c] == Integer.MIN_VALUE)
			{
				continue;
			}
			if ((depth[a] + depth[b] + depth[c]) / 3f >= depthLimit)
			{
				continue;
			}
			int minX = Math.min(projX[a], Math.min(projX[b], projX[c]));
			int maxX = Math.max(projX[a], Math.max(projX[b], projX[c]));
			int minY = Math.min(projY[a], Math.min(projY[b], projY[c]));
			int maxY = Math.max(projY[a], Math.max(projY[b], projY[c]));
			if (maxX < bx || minX > bx1 || maxY < by || minY > by1)
			{
				continue;
			}
			// skip faces the game doesn't draw (facing away or fully see-through)
			if ((long) (projY[b] - projY[a]) * (projX[c] - projX[b])
				- (long) (projX[b] - projX[a]) * (projY[c] - projY[b]) <= 0
				|| see != null && (see[i] & 255) >= 254)
			{
				continue;
			}
			clearTriangle(px, stride, w, h, projX[a] - bx, projY[a] - by, projX[b] - bx, projY[b] - by,
				projX[c] - bx, projY[c] - by);
		}
	}

	/** Clears every pixel whose centre is inside the triangle, like a Java2D fill. */
	private static void clearTriangle(int[] px, int stride, int w, int h, int x0, int y0, int x1, int y1, int x2, int y2)
	{
		int top = Math.max(0, Math.min(y0, Math.min(y1, y2)));
		int bottom = Math.min(h - 1, Math.max(y0, Math.max(y1, y2)));
		for (int y = top; y <= bottom; y++)
		{
			// centre of this row
			float cy = y + 0.25f;
			float lo = Float.MAX_VALUE;
			float hi = -Float.MAX_VALUE;
			// where the row crosses each edge
			if ((cy >= y0) != (cy >= y1))
			{
				float x = x0 + (cy - y0) / (y1 - y0) * (x1 - x0);
				lo = Math.min(lo, x);
				hi = Math.max(hi, x);
			}
			if ((cy >= y1) != (cy >= y2))
			{
				float x = x1 + (cy - y1) / (y2 - y1) * (x2 - x1);
				lo = Math.min(lo, x);
				hi = Math.max(hi, x);
			}
			if ((cy >= y2) != (cy >= y0))
			{
				float x = x2 + (cy - y2) / (y0 - y2) * (x0 - x2);
				lo = Math.min(lo, x);
				hi = Math.max(hi, x);
			}
			// the pixels between the crossings
			int from = Math.max(0, (int) Math.ceil(lo - 0.25f));
			int to = Math.min(w, (int) Math.ceil(hi - 0.25f));
			if (from < to)
			{
				Arrays.fill(px, y * stride + from, y * stride + to, 0);
			}
		}
	}

	/**
	 * Marks every face that belongs to the weapon itself. The player's model is the body, cape,
	 * weapon etc. joined together, and its pieces never share corners. So: split the model into
	 * pieces, take the piece with the most faces in the weapon's exact colours as its core, and
	 * add the pieces stored right next to it while they're mostly in the weapon's colour family.
	 * Colour alone isn't enough: a dark weapon's greys also appear on clothes.
	 */
	private void findOwnFaces(int[] measured, int faceCount, int vertexCount, int[] f1, int[] f2, int[] f3,
		Set<Integer> seedColors, short[] unlit, int[] lit, int[] lit3)
	{
		if (ownStamp.length < faceCount)
		{
			ownStamp = new int[faceCount];
		}

		// best: the exact faces measured by comparing the model with and without the weapon
		if (measured != null)
		{
			for (int i = measured[0]; i < measured[1] && i < faceCount; i++)
			{
				ownStamp[i] = frameStamp;
			}
			return;
		}

		// fallback until that's measured: split the model into pieces and pick by colour
		if (piece.length < vertexCount)
		{
			piece = new int[vertexCount];
			pieceFaces = new int[vertexCount];
			pieceExact = new int[vertexCount];
			pieceFamily = new int[vertexCount];
			pieceFirst = new int[vertexCount];
			pieceChosen = new boolean[vertexCount];
		}

		// pieces: corners joined by faces (union-find)
		for (int v = 0; v < vertexCount; v++)
		{
			piece[v] = v;
		}
		for (int i = 0; i < faceCount; i++)
		{
			union(f1[i], f2[i]);
			union(f1[i], f3[i]);
		}

		Set<Integer> seedParts = new HashSet<>();
		for (int col : seedColors)
		{
			seedParts.add(WeaponModel.partOf(col));
		}
		Arrays.fill(pieceFaces, 0, vertexCount, 0);
		Arrays.fill(pieceExact, 0, vertexCount, 0);
		Arrays.fill(pieceFamily, 0, vertexCount, 0);
		Arrays.fill(pieceFirst, 0, vertexCount, Integer.MAX_VALUE);
		Arrays.fill(pieceChosen, 0, vertexCount, false);
		for (int i = 0; i < faceCount; i++)
		{
			if (lit3 != null && lit3[i] == -2)
			{
				continue;
			}
			int root = find(f1[i]);
			int col = faceColor(i, unlit, lit);
			pieceFaces[root]++;
			pieceFirst[root] = Math.min(pieceFirst[root], i);
			if (seedColors.contains(col))
			{
				pieceExact[root]++;
			}
			if (seedParts.contains(WeaponModel.partOf(col)))
			{
				pieceFamily[root]++;
			}
		}

		// the weapon's core: the piece with the most exact weapon colours
		int best = -1;
		List<Integer> pieces = new ArrayList<>();
		for (int v = 0; v < vertexCount; v++)
		{
			if (piece[v] == v && pieceFaces[v] > 0)
			{
				pieces.add(v);
				if (pieceExact[v] > 0 && (best < 0 || pieceExact[v] > pieceExact[best]
					|| (pieceExact[v] == pieceExact[best] && pieceFamily[v] > pieceFamily[best])))
				{
					best = v;
				}
			}
		}
		if (best < 0)
		{
			return;
		}

		// grow along the model's order while neighbouring pieces are mostly weapon-coloured
		pieces.sort((x, y) -> Integer.compare(pieceFirst[x], pieceFirst[y]));
		int at = pieces.indexOf(best);
		pieceChosen[best] = true;
		for (int k = at - 1; k >= 0 && weaponColoured(pieces.get(k)); k--)
		{
			pieceChosen[pieces.get(k)] = true;
		}
		for (int k = at + 1; k < pieces.size() && weaponColoured(pieces.get(k)); k++)
		{
			pieceChosen[pieces.get(k)] = true;
		}

		for (int i = 0; i < faceCount; i++)
		{
			if (pieceChosen[find(f1[i])])
			{
				ownStamp[i] = frameStamp;
			}
		}
	}

	private boolean weaponColoured(int root)
	{
		return pieceFamily[root] >= pieceFaces[root] * 0.3f;
	}

	private int find(int v)
	{
		while (piece[v] != v)
		{
			piece[v] = piece[piece[v]];
			v = piece[v];
		}
		return v;
	}

	private void union(int a, int b)
	{
		int ra = find(a);
		int rb = find(b);
		if (ra != rb)
		{
			piece[rb] = ra;
		}
	}

	/** The megarare's own on/off switch in the plugin settings (RuneLite keeps these cached). */
	private boolean switchedOn(WeaponSetup s)
	{
		switch (s.builtInKey)
		{
			case MegaMegararesConfig.OBLIGATOR:
				return config.obligator();
			case MegaMegararesConfig.SCYTHE:
				return config.scythe();
			case MegaMegararesConfig.TWISTED_BOW:
				return config.twistedBow();
			case MegaMegararesConfig.SHADOW:
				return config.shadow();
			default:
				return false;
		}
	}

	/** Shot trails take the trail's colour, like the weapon's own trail. */
	private Palette shotColors(WeaponSetup s)
	{
		Palette p = s.trailColor != null ? Palette.fromColor(WeaponSetup.argb(s.trailColor)) : s.palette();
		return p.faded(intensityOf(s));
	}

	/** The megarare's own intensity from the plugin settings. */
	private float intensityOf(WeaponSetup s)
	{
		if (s.builtInKey == null)
		{
			// the placeholder before any megarare has been held
			return 1f;
		}
		switch (s.builtInKey)
		{
			case MegaMegararesConfig.OBLIGATOR:
				return config.obligatorIntensity() / 100f;
			case MegaMegararesConfig.SCYTHE:
				return config.scytheIntensity() / 100f;
			case MegaMegararesConfig.TWISTED_BOW:
				return config.twistedBowIntensity() / 100f;
			case MegaMegararesConfig.SHADOW:
				return config.shadowIntensity() / 100f;
			default:
				return 1f;
		}
	}

	/** How far the halo spreads from the glowing parts, in screen pixels (follows the zoom). */
	private float haloBlur()
	{
		return Math.max(4f, 26f * pixelsPerUnit * active.haloSize / 100f);
	}

	/** How far the inner glow spreads from the glowing parts, in screen pixels. */
	private float innerBlur()
	{
		return Math.max(2f, 7f * pixelsPerUnit);
	}

	private void drawHalo(Palette style, int glowCount, int[] f1, int[] f2, int[] f3, float strength)
	{
		// wide soft light around the glowing parts, following their shape
		Color glow = WeaponSetup.orMain(active.haloColor, style);
		drawSoftParts(glow, glowCount, f1, f2, f3, haloBlur(), 0.3f * strength, 0f);
	}

	/**
	 * Draws the glowing faces small, blurs them and lays the result on the effect layer.
	 * {@code blur} is the spread in pixels. {@code faces} also lights the faces themselves (0 for none).
	 */
	private void drawSoftParts(Color color, int glowCount, int[] f1, int[] f2, int[] f3,
		float blur, float alpha, float faces)
	{
		if (glowCount == 0 || alpha <= 0f)
		{
			return;
		}
		// work small, so the blur is only a few pixels wide however big the glow is on screen
		float pad = blur * 2f + 2f;
		int ox = (int) Math.floor(glowMinX - pad);
		int oy = (int) Math.floor(glowMinY - pad);
		float spanX = glowMaxX - glowMinX + pad * 2f;
		float spanY = glowMaxY - glowMinY + pad * 2f;
		float down = Math.max(1f, Math.max(blur / 4f, Math.max(spanX, spanY) / 300f));
		int w = (int) Math.ceil(spanX / down) + 1;
		int h = (int) Math.ceil(spanY / down) + 1;
		// soft spread of half the blur distance, faded out fully by three times that
		float sigma = Math.max(0.5f, blur / 2f / down);
		int r = (int) Math.ceil(sigma * 3f);
		if (blurImage == null || blurImage.getWidth() < w || blurImage.getHeight() < h)
		{
			blurImage = new BufferedImage(Math.max(w, blurImage == null ? 0 : blurImage.getWidth()),
				Math.max(h, blurImage == null ? 0 : blurImage.getHeight()), BufferedImage.TYPE_INT_ARGB_PRE);
		}

		// the faces' shape only (the colour is put in after the blur)
		Graphics2D sg = blurImage.createGraphics();
		try
		{
			sg.setComposite(AlphaComposite.Clear);
			sg.fillRect(0, 0, w, h);
			sg.setComposite(AlphaComposite.SrcOver);
			sg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			sg.setColor(Color.WHITE);
			path.reset();
			for (int k = 0; k < glowCount; k++)
			{
				int i = glowFaces[k];
				path.moveTo((projX[f1[i]] - ox) / down, (projY[f1[i]] - oy) / down);
				path.lineTo((projX[f2[i]] - ox) / down, (projY[f2[i]] - oy) / down);
				path.lineTo((projX[f3[i]] - ox) / down, (projY[f3[i]] - oy) / down);
				path.closePath();
			}
			sg.fill(path);
		}
		finally
		{
			sg.dispose();
		}

		int[] px = ((DataBufferInt) blurImage.getRaster().getDataBuffer()).getData();
		blur(px, blurImage.getWidth(), w, h, gaussian(r, sigma));
		if (blurPeak <= 0.5f)
		{
			return;
		}
		float k = Math.min(1f, alpha) / blurPeak;
		if (faces > 0f)
		{
			// add the lit faces on top of the soft light
			int stride = blurImage.getWidth();
			float[] out = blurOut;
			for (int y = 0; y < h; y++)
			{
				for (int x = 0, at = y * w, in = y * stride; x < w; x++, at++, in++)
				{
					int m = px[in] >>> 24;
					float soft = out[at] * k;
					if (m == 0)
					{
						out[at] = soft;
						continue;
					}
					float face = m * (faces / 255f);
					out[at] = soft + face - soft * face;
				}
			}
			k = 1f;
		}
		blendStretched(ox - layerX, oy - layerY, Math.round(ox + w * down) - ox, Math.round(oy + h * down) - oy,
			w, h, k, color);
	}

	/** Blurs the shape's opacity into blurOut and keeps its brightest value in blurPeak. */
	private void blur(int[] px, int stride, int w, int h, float[] k)
	{
		int r = k.length / 2;
		int n = w * h;
		if (blurTmp.length < n)
		{
			blurTmp = new float[n];
			blurOut = new float[n];
		}
		float[] tmp = blurTmp;
		float[] out = blurOut;
		// across: pixels -> tmp
		for (int y = 0; y < h; y++)
		{
			int row = y * stride;
			for (int x = 0; x < w; x++)
			{
				float a = 0;
				int from = Math.max(0, x - r);
				int to = Math.min(w - 1, x + r);
				for (int s = from; s <= to; s++)
				{
					a += (px[row + s] >>> 24) * k[s - x + r];
				}
				tmp[y * w + x] = a;
			}
		}
		// down: tmp -> out, noting the brightest point
		float peak = 0f;
		for (int y = 0; y < h; y++)
		{
			int from = Math.max(0, y - r);
			int to = Math.min(h - 1, y + r);
			for (int x = 0; x < w; x++)
			{
				float a = 0;
				for (int s = from; s <= to; s++)
				{
					a += tmp[s * w + x] * k[s - y + r];
				}
				out[y * w + x] = a;
				peak = Math.max(peak, a);
			}
		}
		blurPeak = peak;
	}

	/** Stretches the blurred glow over the effect layer in one colour, skipping empty parts. */
	private void blendStretched(int dx, int dy, int dw, int dh, int w, int h, float k, Color color)
	{
		int i0 = Math.max(0, -dx);
		int i1 = Math.min(dw, layerW - dx);
		int j0 = Math.max(0, -dy);
		int j1 = Math.min(dh, layerH - dy);
		if (i0 >= i1 || j0 >= j1)
		{
			return;
		}
		int[] dst = ((DataBufferInt) layer.getRaster().getDataBuffer()).getData();
		int stride = layer.getWidth();
		float[] src = blurOut;
		if (stretchX0.length < dw)
		{
			stretchX0 = new int[dw];
			stretchX1 = new int[dw];
			stretchFx = new float[dw];
			stretchA = new float[dw];
			stretchB = new float[dw];
		}
		if (rowFirst.length < h)
		{
			rowFirst = new int[h];
			rowLast = new int[h];
		}
		// the part of each row that has something to show
		float visible = 0.5f / 255f / k;
		for (int y = 0; y < h; y++)
		{
			int first = w;
			int last = -1;
			for (int x = 0, at = y * w; x < w; x++, at++)
			{
				if (src[at] >= visible)
				{
					if (first == w)
					{
						first = x;
					}
					last = x;
				}
			}
			rowFirst[y] = first;
			rowLast[y] = last;
		}
		float sx = (float) w / dw;
		float sy = (float) h / dh;
		for (int i = i0; i < i1; i++)
		{
			float fx = clamp((i + 0.5f) * sx - 0.5f, 0f, w - 1);
			int ix = (int) fx;
			stretchX0[i] = ix;
			stretchX1[i] = Math.min(ix + 1, w - 1);
			stretchFx[i] = fx - ix;
		}
		// the colour at every opacity
		int cr = color.getRed();
		int cg = color.getGreen();
		int cb = color.getBlue();
		for (int sa = 0; sa < 256; sa++)
		{
			stretchColor[sa] = sa << 24 | div255(cr * sa) << 16 | div255(cg * sa) << 8 | div255(cb * sa);
		}
		int rowA = -1;
		int rowB = -1;
		int lo = 0;
		int hi = -1;
		for (int j = j0; j < j1; j++)
		{
			float fy = clamp((j + 0.5f) * sy - 0.5f, 0f, h - 1);
			int iy = (int) fy;
			int iy2 = Math.min(iy + 1, h - 1);
			float u = fy - iy;
			if (iy != rowA || iy2 != rowB)
			{
				// next pair of rows: stretch both across
				rowA = iy;
				rowB = iy2;
				int from = Math.min(rowFirst[iy], rowFirst[iy2]);
				int to = Math.max(rowLast[iy], rowLast[iy2]);
				if (to < 0)
				{
					lo = 0;
					hi = -1;
					continue;
				}
				lo = Math.max(i0, (int) ((from - 0.5f) / sx - 0.5f));
				hi = Math.min(i1 - 1, (int) Math.ceil((to + 1.5f) / sx - 0.5f));
				int ra = iy * w;
				int rb = iy2 * w;
				for (int i = lo; i <= hi; i++)
				{
					int xa = stretchX0[i];
					int xb = stretchX1[i];
					float t = stretchFx[i];
					stretchA[i] = (src[ra + xa] + (src[ra + xb] - src[ra + xa]) * t) * k;
					stretchB[i] = (src[rb + xa] + (src[rb + xb] - src[rb + xa]) * t) * k;
				}
			}
			int row = (dy + j) * stride + dx;
			for (int i = lo; i <= hi; i++)
			{
				float a = stretchA[i] + (stretchB[i] - stretchA[i]) * u;
				if (a < 0.5f / 255f)
				{
					continue;
				}
				int sa = a >= 1f ? 255 : (int) (a * 255f + 0.5f);
				int d = dst[row + i];
				if (d == 0)
				{
					dst[row + i] = stretchColor[sa];
					continue;
				}
				// blend over what's there, two channels at a time
				int keep = 255 - sa;
				int rbp = (d & 0xFF00FF) * keep + 0x800080;
				rbp = (rbp + (rbp >>> 8 & 0xFF00FF)) >>> 8 & 0xFF00FF;
				int ag = (d >>> 8 & 0xFF00FF) * keep + 0x800080;
				ag = ag + (ag >>> 8 & 0xFF00FF) & 0xFF00FF00;
				dst[row + i] = stretchColor[sa] + (ag | rbp);
			}
		}
	}

	private static int div255(int v)
	{
		return LayerPainter.div255(v);
	}

	/** A gaussian blur kernel reaching {@code r} pixels each way, adding up to 1. */
	private static float[] gaussian(int r, float sigma)
	{
		float[] k = new float[r * 2 + 1];
		float total = 0f;
		for (int i = -r; i <= r; i++)
		{
			k[i + r] = (float) Math.exp(-(i * i) / (2f * sigma * sigma));
			total += k[i + r];
		}
		for (int i = 0; i < k.length; i++)
		{
			k[i] /= total;
		}
		return k;
	}

	private void drawInnerGlow(Palette style, int glowCount, int[] f1, int[] f2, int[] f3, float strength)
	{
		Color color = WeaponSetup.orMain(active.innerGlowColor, style);
		// soft light around the glowing parts, with the faces themselves lit a little
		float once = Math.min(1f, 0.2f * strength);
		drawSoftParts(color, glowCount, f1, f2, f3, innerBlur(), 0.4f * strength, 1f - (1f - once) * (1f - once));
	}

	private void spawnEmbers(float radius, float scale, float vx, float vy, float dt, float density, float groundBelow)
	{
		EmberDesign design = active.emberStyle;
		emberDebt += EMBERS_PER_SECOND * design.getRate() * density * dt;
		while (emberDebt >= 1f && emberCount < MAX_EMBERS)
		{
			emberDebt -= 1f;
			// spawned around (0, 0) on its own sheet, which is placed at the weapon below
			pickSpawnPoint(groundBelow);
			Particle p = emberFx.spawn(design, 0f, 0f, spawnScatter(radius), scale, vx, vy, spawnGround);
			p.size *= active.emberSize / 100f * BASE_EMBER_SIZE;
			p.maxLife *= active.emberLifespan / 100f * BASE_EMBER_LIFESPAN;
			p.life = p.maxLife;
			placeAtWeapon(p);
			particles.add(p);
			emberCount++;
		}
		emberDebt = Math.min(emberDebt, 1f);
	}

	/**
	 * You hit {@code target} (a max hit if the game marked it so): a burst of sparks there next
	 * frame, if the held megarare's sparks fly on that kind of hit.
	 */
	void hit(Actor target, boolean max)
	{
		// a bow or staff sparks at the target only if set to (Target or Both)
		if ((max || !active.maxHitsOnly) && (active.shots() == null || active.targetSparks) && maxHits.size() < 8)
		{
			maxHits.add(target);
		}
	}

	/**
	 * A burst of sparks: off a melee weapon's glowing parts, or for a bow or staff (whose hit lands
	 * long after the shot left it) out of the middle of the target.
	 */
	private void spawnHitSparks(Actor target, float scale, WorldView wv)
	{
		boolean contact = active.shots() == null && active.hitSparksAtContact && target != null;
		boolean atWeapon = !contact && (active.shots() == null || target == null);
		LocalPoint at = atWeapon ? null : target.getLocalLocation();
		if (at == null && !atWeapon)
		{
			return;
		}
		if (contact)
		{
			aimAtContact(target, at, wv);
		}
		int count = Math.round(MAX_HIT_SPARKS * intensity * active.sparkAmount / 100f);
		float groundZ = at == null ? 0f : Perspective.getTileHeight(client, at, wv.getPlane());
		for (int n = 0; n < count && sparkCount < MAX_SPARKS; n++)
		{
			Particle p = new Particle();
			float ang = random.nextFloat() * TWO_PI;
			float spd = (100f + random.nextFloat() * 220f) * scale * SPARK_SCALE;
			p.vx = (float) Math.cos(ang) * spd;
			// mostly upwards, like a shower
			p.vy = (float) Math.sin(ang) * spd * 0.6f - 120f * scale * SPARK_SCALE;
			p.maxLife = 0.3f + random.nextFloat() * 0.35f;
			p.life = p.maxLife;
			p.size = (1.2f + random.nextFloat() * 0.8f) * scale * SPARK_SCALE * active.sparkSize / 100f;
			p.gravity = 420f * scale * SPARK_SCALE;
			if (atWeapon)
			{
				// from a random spot on the blade (or the glowing parts), like swing sparks
				if (!pickSparkPoint())
				{
					// the hit landed with the blade behind you: anywhere on it
					pickPointOn(sparkPart[random.nextInt(sparkPart.length)]);
				}
				placeAtWeapon(p);
			}
			else if (contact)
			{
				placeAtWeapon(p);
			}
			else
			{
				p.originX = at.getX();
				p.originY = at.getY();
				p.originZ = groundZ - target.getLogicalHeight() * 0.6f;
				p.rightX = cameraRightX;
				p.rightY = cameraRightY;
				p.pixelsPerUnit = pixelsPerUnit;
			}
			particles.add(p);
			sparkCount++;
		}
	}

	/**
	 * A burst of sparks as shot {@code shot} is fired: off the weapon's spark part (the Shadow's
	 * orb) or its picked glowing parts (the bow's tips), or, if those can't be found this frame,
	 * where the arrow or spell leaves the weapon.
	 */
	private void spawnShotSparks(float scale, int shot, WorldView wv)
	{
		boolean onWeapon = hasBall && (sparkPart.length > 0 || glowByFace);
		if (!onWeapon)
		{
			scale = aimAtShot(shotFrom[shot], wv);
		}
		int count = Math.round(SHOT_SPARKS * intensity * active.shotSparkAmount / 100f);
		for (int n = 0; n < count && sparkCount < MAX_SPARKS; n++)
		{
			Particle p = new Particle();
			float ang = random.nextFloat() * TWO_PI;
			// as big and as fast as a hit's burst, so the cast reads as clearly as the hit
			float spd = (100f + random.nextFloat() * 220f) * scale * SPARK_SCALE;
			p.vx = (float) Math.cos(ang) * spd;
			p.vy = (float) Math.sin(ang) * spd * 0.6f - 100f * scale * SPARK_SCALE;
			p.maxLife = 0.3f + random.nextFloat() * 0.35f;
			p.life = p.maxLife;
			p.size = (1.3f + random.nextFloat() * 0.9f) * scale * SPARK_SCALE * active.shotSparkSize / 100f;
			p.gravity = 420f * scale * SPARK_SCALE;
			// from the built-in spark part (the Shadow's orb), all of it, or else the glowing parts
			if (onWeapon && sparkPart.length > 0)
			{
				pickPointOn(sparkPart[random.nextInt(sparkPart.length)]);
			}
			else if (onWeapon)
			{
				pickSpawnPoint(0f);
			}
			placeAtWeapon(p);
			particles.add(p);
			sparkCount++;
		}
	}

	private void spawnSparks(float radius, float scale, float vx, float vy, float dt)
	{
		float speed = (float) Math.hypot(vx, vy);
		// slow drift makes no sparks; speed is already smoothed, capped and camera-proof
		if (speed < 120f * scale)
		{
			return;
		}
		sparkDebt += speed * dt / scale * SPARKS_PER_PIXEL * intensity * active.sparkAmount / 100f
			* active.swingSparkShare / 100f;
		while (sparkDebt >= 1f && sparkCount < MAX_SPARKS)
		{
			if (!pickSparkPoint())
			{
				// drawn back behind you, winding up: sparks only as it swings round in front
				sparkDebt = 0f;
				break;
			}
			sparkDebt -= 1f;
			Particle p = new Particle();
			float ang = random.nextFloat() * TWO_PI;
			// their own launch; what they inherit from the swing is smoothed and capped separately
			float spd = (60f + random.nextFloat() * 160f) * scale * SPARK_SCALE;
			float dist = random.nextFloat() * spawnScatter(radius) * 0.6f;
			p.x = (float) Math.cos(ang) * dist;
			p.y = (float) Math.sin(ang) * dist;
			p.vx = vx * 0.35f + (float) Math.cos(ang) * spd;
			p.vy = vy * 0.35f + (float) Math.sin(ang) * spd - 40f * scale * SPARK_SCALE;
			p.maxLife = 0.2f + random.nextFloat() * 0.25f;
			p.life = p.maxLife;
			p.size = (1.0f + random.nextFloat() * 0.6f) * scale * SPARK_SCALE * active.sparkSize / 100f;
			p.gravity = 420f * scale * SPARK_SCALE;
			placeAtWeapon(p);
			particles.add(p);
			sparkCount++;
		}
		sparkDebt = Math.min(sparkDebt, 3f);
	}

	/**
	 * Picks where the next particle starts: a random spot on a random glowing face, so particles
	 * come from the glowing parts themselves (the weapon's centre if none can be seen).
	 */
	/**
	 * Sparks fly off the blade, not the shaft (the built-in part the trail follows), or off the
	 * built-in spark part (Tumeken's shadow's orb), when there is one.
	 */
	private void findSparkPart(int[] block, int faceCount)
	{
		int start = block == null ? -1 : block[0];
		if (active == sparkPartSetup && start == sparkPartStart && faceCount == sparkPartFaces)
		{
			return;
		}
		sparkPartSetup = active;
		sparkPartStart = start;
		sparkPartFaces = faceCount;
		int size = block == null ? -1 : block[1] - block[0];
		if (active != null && !active.sparkFaces.isEmpty() && size == active.sparkFacesOf)
		{
			sparkPart = partFaces(active.sparkFaces, start, faceCount);
		}
		else if (active != null && !active.trailFaces.isEmpty() && size == active.trailFacesOf)
		{
			sparkPart = partFaces(active.trailFaces, start, faceCount);
		}
		else
		{
			sparkPart = new int[0];
		}
	}

	/**
	 * A random spot to start a spark: on the blade if the weapon has one, else on any glowing
	 * face. Only the part of the blade in front of you (a Scythe draws its blade back behind you
	 * before it swings), and of that, the part on the camera's side of your body while there is
	 * one, so your body doesn't hide them.
	 *
	 * @return false if the whole blade is behind you (no spot was picked)
	 */
	private boolean pickSparkPoint()
	{
		if (sparkPart.length == 0)
		{
			pickSpawnPoint(0f);
			return true;
		}
		if (!bladeAhead())
		{
			return false;
		}
		if (sparkFrontCount > 0)
		{
			pickPointOn(sparkFront[random.nextInt(sparkFrontCount)]);
		}
		else
		{
			pickPointOn(sparkFront[sparkPart.length - 1 - random.nextInt(sparkAheadCount)]);
		}
		return true;
	}

	/** Some of the blade is in front of you this frame (or the weapon has no blade part). */
	private boolean bladeAhead()
	{
		if (sparkPart.length == 0)
		{
			return true;
		}
		if (sparkFrontStamp != frameStamp)
		{
			sparkFrontStamp = frameStamp;
			if (sparkFront.length < sparkPart.length)
			{
				sparkFront = new int[sparkPart.length];
			}
			// faces ahead of you: the ones on the camera's side first, the rest from the end
			sparkFrontCount = 0;
			sparkAheadCount = 0;
			int back = sparkPart.length;
			for (int i : sparkPart)
			{
				int a = frameF1[i];
				int b = frameF2[i];
				int c = frameF3[i];
				// you face towards -z in the model
				if ((frameModelZ[a] + frameModelZ[b] + frameModelZ[c]) / 3f >= -IN_FRONT)
				{
					continue;
				}
				sparkAheadCount++;
				// smaller depth is closer to the camera; 0 is your middle
				if ((depth[a] + depth[b] + depth[c]) / 3f < -IN_FRONT)
				{
					sparkFront[sparkFrontCount++] = i;
				}
				else
				{
					sparkFront[--back] = i;
				}
			}
		}
		return sparkAheadCount > 0;
	}

	/**
	 * Aims the next particles at where your weapon meets {@code target}: on the line from you
	 * towards it, halfway between its near side and its middle, at half its height.
	 */
	private void aimAtContact(Actor target, LocalPoint at, WorldView wv)
	{
		float dx = at.getX() - frameBaseX;
		float dy = at.getY() - frameBaseY;
		float dist = (float) Math.hypot(dx, dy);
		if (dist < 1f)
		{
			// standing on it: the way you face (-z in the model)
			dx = -frameRotSin;
			dy = -frameRotCos;
		}
		else
		{
			dx /= dist;
			dy /= dist;
		}
		WorldArea area = target.getWorldArea();
		float halfSize = (area != null ? area.getWidth() : 1) * Perspective.LOCAL_HALF_TILE_SIZE;
		float reach = Math.max(Perspective.LOCAL_HALF_TILE_SIZE, dist - halfSize * 0.5f);
		spawnWX = frameBaseX + dx * reach;
		spawnWY = frameBaseY + dy * reach;
		float above = target.getLogicalHeight() * 0.5f;
		LocalPoint spot = new LocalPoint((int) spawnWX, (int) spawnWY, wv);
		spawnWZ = Perspective.getTileHeight(client, spot, wv.getPlane()) - above;
		spawnGround = above * pixelsPerUnit;
	}

	/**
	 * Aims the next particles at where a shot left the weapon (a point in the world), facing the
	 * camera as it is now.
	 *
	 * @return how big to make the sparks there
	 */
	private float aimAtShot(float[] at, WorldView wv)
	{
		spawnWX = at[0];
		spawnWY = at[1];
		spawnWZ = at[2];
		spawnGround = 0f;
		float yaw = client.getCameraFpYaw();
		cameraRightX = (float) Math.cos(yaw);
		cameraRightY = (float) Math.sin(yaw);
		velX3d[0] = at[0];
		velY3d[0] = at[1];
		velZ3d[0] = at[2];
		velX3d[1] = at[0] + cameraRightX * 64f;
		velY3d[1] = at[1] + cameraRightY * 64f;
		velZ3d[1] = at[2];
		Perspective.modelToCanvas(client, wv, 2, 0, 0, 0, 0, velX3d, velY3d, velZ3d, velOutX, velOutY);
		if (velOutY[0] != Integer.MIN_VALUE && velOutY[1] != Integer.MIN_VALUE)
		{
			float ppu = (float) Math.hypot(velOutX[1] - velOutX[0], velOutY[1] - velOutY[0]) / 64f;
			if (ppu > 0.001f)
			{
				pixelsPerUnit = ppu;
			}
		}
		// about the size of a bow or staff's glowing parts
		return partScale(24f * pixelsPerUnit);
	}

	private void pickSpawnPoint(float centreGround)
	{
		spawnWX = ballWX;
		spawnWY = ballWY;
		spawnWZ = ballWZ;
		spawnGround = centreGround;
		if (spawnFaceCount == 0)
		{
			return;
		}
		pickPointOn(glowFaces[random.nextInt(spawnFaceCount)]);
	}

	/** A random spot on face {@code i} of this frame's model, into the spawn point. */
	private void pickPointOn(int i)
	{
		int a = frameF1[i];
		int b = frameF2[i];
		int c = frameF3[i];
		float r1 = random.nextFloat();
		float r2 = random.nextFloat();
		if (r1 + r2 > 1f)
		{
			r1 = 1f - r1;
			r2 = 1f - r2;
		}
		float mx = frameModelX[a] + (frameModelX[b] - frameModelX[a]) * r1 + (frameModelX[c] - frameModelX[a]) * r2;
		float my = frameModelY[a] + (frameModelY[b] - frameModelY[a]) * r1 + (frameModelY[c] - frameModelY[a]) * r2;
		float mz = frameModelZ[a] + (frameModelZ[b] - frameModelZ[a]) * r1 + (frameModelZ[c] - frameModelZ[a]) * r2;
		spawnWX = frameBaseX + mx * frameRotCos + mz * frameRotSin;
		spawnWY = frameBaseY + mz * frameRotCos - mx * frameRotSin;
		spawnWZ = frameBaseZ + my;
		spawnGround = -my * pixelsPerUnit;
	}

	/** How far from their start point particles scatter: a little when they start on a glowing face. */
	private float spawnScatter(float weaponRadius)
	{
		return spawnFaceCount > 0 ? Math.max(1.5f, 4f * pixelsPerUnit) : weaponRadius;
	}

	/** Puts the particle's sheet in the world where it starts, facing the camera as it is now. */
	private void placeAtWeapon(Particle p)
	{
		p.originX = spawnWX;
		p.originY = spawnWY;
		p.originZ = spawnWZ;
		p.rightX = cameraRightX;
		p.rightY = cameraRightY;
		p.pixelsPerUnit = pixelsPerUnit;
	}

	private void updateParticles(float dt)
	{
		float emberSpeed = active.emberSpeed / 100f * BASE_EMBER_SPEED;
		emberCount = 0;
		sparkCount = 0;
		// dead particles are dropped in one pass (removing each one would shift the rest every time)
		int kept = 0;
		for (int i = 0; i < particles.size(); i++)
		{
			Particle p = particles.get(i);
			p.life -= dt;
			if (p.life <= 0)
			{
				continue;
			}
			particles.set(kept++, p);
			if (p.design != null)
			{
				emberCount++;
				emberFx.update(p, dt, time, emberSpeed);
				continue;
			}
			sparkCount++;
			// spark
			p.vy += p.gravity * dt;
			p.x += p.vx * dt;
			p.y += p.vy * dt;
		}
		particles.subList(kept, particles.size()).clear();
	}

	/**
	 * Turns every particle's sheet position (plus its streak tail and wisp history) into a world
	 * point and projects them all through the current camera in one go.
	 */
	private void projectParticles(WorldView wv)
	{
		int count = 0;
		for (Particle p : particles)
		{
			count += 2 + p.histCount;
		}
		ensureProjectionCapacity(count);

		int i = 0;
		for (Particle p : particles)
		{
			i = putSheetPoint(p, p.x, p.y, i);
			i = putSheetPoint(p, p.x - p.vx * TAIL_SECONDS, p.y - p.vy * TAIL_SECONDS, i);
			for (int h = 0; h < p.histCount; h++)
			{
				i = putSheetPoint(p, p.hist[h * 2], p.hist[h * 2 + 1], i);
			}
		}
		if (count > 0)
		{
			Perspective.modelToCanvas(client, wv, count, 0, 0, 0, 0, projBufX, projBufY, projBufZ, projOutX, projOutY);
		}

		i = 0;
		for (Particle p : particles)
		{
			p.visible = projOutY[i] != Integer.MIN_VALUE && projOutY[i + 1] != Integer.MIN_VALUE;
			p.sx = projOutX[i];
			p.sy = projOutY[i];
			p.tx = projOutX[i + 1];
			p.ty = projOutY[i + 1];
			// keeps its size in the world: bigger when zoomed in, smaller when zoomed out
			p.ds = p.size * pixelsPerUnit / p.pixelsPerUnit;
			i += 2;
			for (int h = 0; h < p.histCount; h++)
			{
				boolean ok = projOutY[i] != Integer.MIN_VALUE;
				p.histS[h * 2] = ok ? projOutX[i] : p.sx;
				p.histS[h * 2 + 1] = ok ? projOutY[i] : p.sy;
				i++;
			}
		}
	}

	private int putSheetPoint(Particle p, float u, float v, int i)
	{
		float units = 1f / p.pixelsPerUnit;
		projBufX[i] = p.originX + p.rightX * u * units;
		projBufY[i] = p.originY + p.rightY * u * units;
		projBufZ[i] = p.originZ + v * units;
		return i + 1;
	}

	/** Puts this frame's trail and ribbon on screen, placed at where the player stands now. */
	private void projectTrail(WorldView wv)
	{
		// placed at where the player stands now (or, "when moving", where they were left)
		float baseX = frameBaseX - trailBaseX();
		float baseY = frameBaseY - trailBaseY();
		float baseZ = frameBaseZ - trailBaseZ();

		trailSize = 0;
		int count = trailWorld.size();
		if (count > 0)
		{
			ensureProjectionCapacity(count);
			int i = 0;
			for (float[] t : trailWorld)
			{
				projBufX[i] = baseX + t[0];
				projBufY[i] = baseY + t[1];
				projBufZ[i] = baseZ + t[2];
				i++;
			}
			Perspective.modelToCanvas(client, wv, count, 0, 0, 0, 0, projBufX, projBufY, projBufZ, projOutX, projOutY);
			i = 0;
			for (float[] t : trailWorld)
			{
				if (projOutY[i] != Integer.MIN_VALUE)
				{
					float[] out = reuse(trail, trailSize++, 3);
					out[0] = projOutX[i];
					out[1] = projOutY[i];
					out[2] = t[3];
				}
				i++;
			}
		}

		ribbonSize = 0;
		ribbonMinX = Float.MAX_VALUE;
		ribbonMinY = Float.MAX_VALUE;
		ribbonMaxX = -Float.MAX_VALUE;
		ribbonMaxY = -Float.MAX_VALUE;
		count = ribbonWorld.size();
		if (count > 0)
		{
			// both ends of every entry in one go: tips at 2i, heels at 2i + 1
			ensureProjectionCapacity(count * 2);
			int i = 0;
			for (float[] r : ribbonWorld)
			{
				for (int e = 0; e < 2; e++)
				{
					projBufX[i] = baseX + r[e * 3];
					projBufY[i] = baseY + r[e * 3 + 1];
					projBufZ[i] = baseZ + r[e * 3 + 2];
					i++;
				}
			}
			Perspective.modelToCanvas(client, wv, count * 2, 0, 0, 0, 0, projBufX, projBufY, projBufZ, projOutX, projOutY);
			i = 0;
			for (float[] r : ribbonWorld)
			{
				int tx = projOutX[i];
				int ty = projOutY[i];
				int hx = projOutX[i + 1];
				int hy = projOutY[i + 1];
				i += 2;
				if (ty == Integer.MIN_VALUE || hy == Integer.MIN_VALUE)
				{
					continue;
				}
				float[] out = reuse(ribbon, ribbonSize++, 5);
				out[0] = tx;
				out[1] = ty;
				out[2] = hx;
				out[3] = hy;
				out[4] = r[6];
				ribbonMinX = Math.min(ribbonMinX, Math.min(tx, hx));
				ribbonMinY = Math.min(ribbonMinY, Math.min(ty, hy));
				ribbonMaxX = Math.max(ribbonMaxX, Math.max(tx, hx));
				ribbonMaxY = Math.max(ribbonMaxY, Math.max(ty, hy));
			}
		}
	}

	/** Entry {@code i} of a list of reused arrays, adding one of {@code size} if there isn't one yet. */
	private static float[] reuse(List<float[]> list, int i, int size)
	{
		if (i == list.size())
		{
			list.add(new float[size]);
		}
		return list.get(i);
	}

	/** Where stored trail points are measured from: the world's origin "when moving", else the player. */
	private float trailBaseX()
	{
		return active.trailWhileMoving ? frameBaseX : 0f;
	}

	private float trailBaseY()
	{
		return active.trailWhileMoving ? frameBaseY : 0f;
	}

	private float trailBaseZ()
	{
		return active.trailWhileMoving ? frameBaseZ : 0f;
	}

	private void clearTrails()
	{
		trailWorld.clear();
		ribbonWorld.clear();
		trailSize = 0;
		ribbonSize = 0;
		partWeapon = -2;
	}

	/** Whether the trail is the ribbon (its saved name is still AFTERIMAGE, so old saves load). */
	private boolean ribbonStyle()
	{
		return active.trailStyle == TrailStyle.AFTERIMAGE;
	}

	/** Draw size for a trail or particles whose part has this radius on screen (like the weapon scale). */
	private static float partScale(float radiusPx)
	{
		return clamp(radiusPx / 12f, 0.5f, 2.5f);
	}

	/** How big the trail is drawn: from the size of the part it follows, at this zoom. */
	private float trailScale()
	{
		// a long blade would make it very wide: never more than 1.5 times the normal width
		float scale = Math.min(MAX_TRAIL_SCALE, partScale(trailReach * pixelsPerUnit));
		// smoke is wide and soft: from a small part (the Obligator's) it would be too thin to
		// notice, so it's never drawn below the normal size
		return active.trailStyle == TrailStyle.SMOKE ? Math.max(1f, scale) : scale;
	}

	/** Half the width of the widest line the trail style draws at this scale. */
	private float trailHalfWidth(float scale)
	{
		switch (active.trailStyle)
		{
			case SMOKE:
				// its widest band, fully grown
				return SMOKE_WIDTHS[0] * scale;
			case SOFT:
				return SOFT_WIDTHS[0] * scale / 2f;
			default:
				return 7f * scale / 2f + 1f;
		}
	}

	/**
	 * Adds this frame's point to the trail (or the ribbon). Which part it follows is worked out
	 * once, when the glowing faces change. A point is only added once the part has moved: the
	 * game moves the weapon in steps while we draw far more often, so most frames add nothing.
	 */
	private void recordTrails(int weaponId, int glowCount, int[] f1, int[] f2, int[] f3, int[] block, int faceCount)
	{
		// a built-in part to follow (a Scythe's blade), while the weapon's model still matches
		boolean ownPart = !active.trailFaces.isEmpty() && block != null && block[1] - block[0] == active.trailFacesOf;
		int first = glowCount > 0 ? glowFaces[0] : -1;
		int last = glowCount > 0 ? glowFaces[glowCount - 1] : -1;
		// switching "when moving" changes what the stored points are relative to: start afresh
		if (weaponId != partWeapon || active != partSetup || active.trailWhileMoving != partMoving || ownPart != partOwn
			|| (!ownPart && (glowCount != partGlowCount || first != partFirst || last != partLast)))
		{
			partWeapon = weaponId;
			partSetup = active;
			partMoving = active.trailWhileMoving;
			partOwn = ownPart;
			partGlowCount = glowCount;
			partFirst = first;
			partLast = last;
			trailPart = ownPart ? partFaces(active.trailFaces, block[0], faceCount) : biggestPiece(glowCount, f1, f2, f3);
			trailWorld.clear();
			ribbonWorld.clear();
			trailReach = Math.max(4f, reach(trailPart, f1, f2, f3));
			int[] ends = farthestPair(trailPart, f1, f2, f3);
			ribbonTip = ends[0];
			ribbonHeel = ends[1];
		}
		// a teleport (or a jump of more than 3 tiles) would draw a streak across the screen
		boolean jumped = Math.abs(frameBaseX - prevBaseX) + Math.abs(frameBaseY - prevBaseY) > 3 * 128;
		prevBaseX = frameBaseX;
		prevBaseY = frameBaseY;
		if (jumped && active.trailWhileMoving)
		{
			trailWorld.clear();
			ribbonWorld.clear();
		}
		if (trailPart.length == 0)
		{
			return;
		}

		if (ribbonStyle())
		{
			if (ribbonTip < 0)
			{
				return;
			}
			float tx = worldX(ribbonTip);
			float ty = worldY(ribbonTip);
			float tz = frameModelY[ribbonTip] + trailBaseZ();
			float hx = worldX(ribbonHeel);
			float hy = worldY(ribbonHeel);
			float hz = frameModelY[ribbonHeel] + trailBaseZ();
			float[] newest = ribbonWorld.peekFirst();
			if (newest == null || moved(newest, 0, tx, ty, tz) || moved(newest, 3, hx, hy, hz))
			{
				ribbonWorld.addFirst(new float[]{tx, ty, tz, hx, hy, hz, 0f});
			}
			return;
		}

		// the part's centre, as the model is posed this frame
		float cx = 0;
		float cy = 0;
		float cz = 0;
		for (int i : trailPart)
		{
			cx += faceMid(frameModelX, f1, f2, f3, i);
			cy += faceMid(frameModelY, f1, f2, f3, i);
			cz += faceMid(frameModelZ, f1, f2, f3, i);
		}
		cx /= trailPart.length;
		cy /= trailPart.length;
		cz /= trailPart.length;
		float ox = cx * frameRotCos + cz * frameRotSin + trailBaseX();
		float oy = cz * frameRotCos - cx * frameRotSin + trailBaseY();
		float oz = cy + trailBaseZ();
		float[] newest = trailWorld.peekFirst();
		if (newest == null || moved(newest, 0, ox, oy, oz))
		{
			trailWorld.addFirst(new float[]{ox, oy, oz, 0f});
		}
	}

	/** Whether the point at {@code at} in {@code p} is more than half a game unit from (x, y, z). */
	private static boolean moved(float[] p, int at, float x, float y, float z)
	{
		float dx = p[at] - x;
		float dy = p[at + 1] - y;
		float dz = p[at + 2] - z;
		return dx * dx + dy * dy + dz * dz > 0.25f;
	}

	/** How far the part reaches from its centre, in game units (it doesn't change as it swings). */
	private float reach(int[] faces, int[] f1, int[] f2, int[] f3)
	{
		if (faces.length == 0)
		{
			return 0f;
		}
		float cx = 0;
		float cy = 0;
		float cz = 0;
		for (int i : faces)
		{
			cx += faceMid(frameModelX, f1, f2, f3, i);
			cy += faceMid(frameModelY, f1, f2, f3, i);
			cz += faceMid(frameModelZ, f1, f2, f3, i);
		}
		cx /= faces.length;
		cy /= faces.length;
		cz /= faces.length;
		float reach = 0;
		for (int i : faces)
		{
			float dx = faceMid(frameModelX, f1, f2, f3, i) - cx;
			float dy = faceMid(frameModelY, f1, f2, f3, i) - cy;
			float dz = faceMid(frameModelZ, f1, f2, f3, i) - cz;
			reach = Math.max(reach, (float) Math.sqrt(dx * dx + dy * dy + dz * dz));
		}
		return reach;
	}

	/** A vertex of the posed model, turned the way the player faces, where trail points are kept. */
	private float worldX(int v)
	{
		return frameModelX[v] * frameRotCos + frameModelZ[v] * frameRotSin + trailBaseX();
	}

	private float worldY(int v)
	{
		return frameModelZ[v] * frameRotCos - frameModelX[v] * frameRotSin + trailBaseY();
	}

	/** The two corners of these faces that are farthest apart (a blade's tip and heel), as vertex numbers. */
	private int[] farthestPair(int[] faces, int[] f1, int[] f2, int[] f3)
	{
		if (faces.length == 0)
		{
			return new int[]{-1, -1};
		}
		Set<Integer> corners = new HashSet<>();
		for (int i : faces)
		{
			corners.add(f1[i]);
			corners.add(f2[i]);
			corners.add(f3[i]);
		}
		int[] v = corners.stream().mapToInt(Integer::intValue).toArray();
		int[] best = {-1, -1};
		float most = -1f;
		for (int i = 0; i < v.length; i++)
		{
			for (int j = i + 1; j < v.length; j++)
			{
				float dx = frameModelX[v[i]] - frameModelX[v[j]];
				float dy = frameModelY[v[i]] - frameModelY[v[j]];
				float dz = frameModelZ[v[i]] - frameModelZ[v[j]];
				float d = dx * dx + dy * dy + dz * dz;
				if (d > most)
				{
					most = d;
					best[0] = v[i];
					best[1] = v[j];
				}
			}
		}
		return best;
	}

	/** The given positions within the weapon's faces, as face numbers in the whole model. */
	private static int[] partFaces(List<Integer> positions, int start, int faceCount)
	{
		return positions.stream().mapToInt(p -> start + p).filter(i -> i >= 0 && i < faceCount).toArray();
	}

	private static float faceMid(float[] v, int[] f1, int[] f2, int[] f3, int i)
	{
		return (v[f1[i]] + v[f2[i]] + v[f3[i]]) / 3f;
	}

	/**
	 * Without a built-in part, the trail follows the biggest connected piece of the glowing
	 * faces (faces that touch): it stays on a real part instead of the empty space between parts.
	 */
	private int[] biggestPiece(int glowCount, int[] f1, int[] f2, int[] f3)
	{
		if (glowCount == 0)
		{
			return new int[0];
		}
		// join faces that share a corner (by position, as split meshes repeat corners)
		int[] parent = new int[glowCount];
		for (int k = 0; k < glowCount; k++)
		{
			parent[k] = k;
		}
		Map<Long, Integer> firstAt = new HashMap<>();
		for (int k = 0; k < glowCount; k++)
		{
			int i = glowFaces[k];
			for (int corner = 0; corner < 3; corner++)
			{
				int v = corner == 0 ? f1[i] : corner == 1 ? f2[i] : f3[i];
				long at = (Math.round(frameModelX[v]) & 0x1FFFFFL) << 42
					| (Math.round(frameModelY[v]) & 0x1FFFFFL) << 21
					| (Math.round(frameModelZ[v]) & 0x1FFFFFL);
				Integer other = firstAt.putIfAbsent(at, k);
				if (other != null)
				{
					int a = root(parent, other);
					int b = root(parent, k);
					if (a != b)
					{
						parent[b] = a;
					}
				}
			}
		}
		int[] size = new int[glowCount];
		int biggest = 0;
		for (int k = 0; k < glowCount; k++)
		{
			int r = root(parent, k);
			size[r]++;
			if (size[r] > size[biggest])
			{
				biggest = r;
			}
		}
		int[] faces = new int[size[biggest]];
		int n = 0;
		for (int k = 0; k < glowCount; k++)
		{
			if (root(parent, k) == biggest)
			{
				faces[n++] = glowFaces[k];
			}
		}
		return faces;
	}

	private static int root(int[] parent, int k)
	{
		while (parent[k] != k)
		{
			parent[k] = parent[parent[k]];
			k = parent[k];
		}
		return k;
	}

	private void ensureProjectionCapacity(int count)
	{
		if (projBufX.length < count)
		{
			int size = Math.max(count, projBufX.length * 2);
			projBufX = new float[size];
			projBufY = new float[size];
			projBufZ = new float[size];
			projOutX = new int[size];
			projOutY = new int[size];
		}
	}

	private void drawParticles(Graphics2D g, Palette style)
	{
		// sparks can have their own colour; the glow around them and their bright streak come from it
		Palette sparkColors = active.sparkColor != null ? Palette.fromColor(WeaponSetup.argb(active.sparkColor)) : style;
		for (Particle p : particles)
		{
			if (!p.visible)
			{
				continue;
			}
			if (p.design != null)
			{
				emberFx.draw(g, p, style, time);
				continue;
			}
			// spark: short glowing streak along its motion
			float f = p.life / p.maxLife;
			painter.line(p.sx, p.sy, p.tx, p.ty, 3f * p.ds, sparkColors.getGlow(), 0.35f * f);
			painter.line(p.sx, p.sy, p.tx, p.ty, 1.2f * p.ds, sparkColors.getSpark(), f);
		}
	}

	/** The weapon's trail strength setting: 1 is the tuned look (higher can't pass fully solid). */
	private float trailStrength()
	{
		return active.trailStrength / 100f;
	}

	private void drawTrail(Graphics2D g, Palette style, float scale)
	{
		switch (active.trailStyle)
		{
			case SOFT:
				// wide faint blur, narrowing as it fades
				drawBandTrail(g, style.getGlow(), scale, SOFT_WIDTHS, SOFT_ALPHAS, 1f, 0.4f);
				break;
			case SMOKE:
				// greyish, and billowing out wider as it fades
				drawBandTrail(g, mixColor(style.getGlow(), new Color(120, 120, 130), 0.35f), scale,
					SMOKE_WIDTHS, SMOKE_ALPHAS, 0.6f, 2f);
				break;
			case AFTERIMAGE:
				drawRibbonTrail(g, style);
				break;
			case NEON:
			default:
				drawNeonTrail(g, style, scale);
				break;
		}
	}

	/**
	 * A few wide see-through bands stacked on each other along the trail (soft in the middle,
	 * fading at the edges), fading with age and going from {@code startWidth} to
	 * {@code endWidth} times their width, smoothly along the whole trail.
	 */
	private void drawBandTrail(Graphics2D g, Color color, float scale, float[] widths, float[] alphas,
		float startWidth, float endWidth)
	{
		int n = trailSize;
		if (n < 2)
		{
			return;
		}
		bands.ensure(n);
		for (int i = 0; i < n; i++)
		{
			float[] p = trail.get(i);
			bands.x[i] = p[0];
			bands.y[i] = p[1];
			bands.k[i] = clamp(p[2] / trailSeconds, 0f, 1f);
		}
		bands.prepare(n);
		for (int band = 0; band < widths.length; band++)
		{
			bands.band(g, widths[band] * scale * startWidth / 2f, endWidth / startWidth, color,
				alphas[band] * trailStrength());
		}
	}

	/**
	 * A ribbon of light stretched between the part's two ends (a blade's tip and heel) as they
	 * swing, like a sword trail: the shape of the blade's sweep, in one piece, fading with age.
	 * Built from a few long pieces like the soft trail, so it costs about as little.
	 */
	private void drawRibbonTrail(Graphics2D g, Palette style)
	{
		final int chunks = 12;
		int n = ribbonSize;
		if (n < 2)
		{
			return;
		}
		// the tip is whichever end travels farther (the ends are found without knowing which is which)
		float tipPath = 0f;
		float basePath = 0f;
		for (int i = 1; i < n; i++)
		{
			float[] a = ribbon.get(i - 1);
			float[] b = ribbon.get(i);
			tipPath += Math.abs(b[0] - a[0]) + Math.abs(b[1] - a[1]);
			basePath += Math.abs(b[2] - a[2]) + Math.abs(b[3] - a[3]);
		}
		int tip = tipPath >= basePath ? 0 : 2;
		Color bright = mixColor(style.getGlow(), style.getCore(), 0.5f);
		Stroke oldStroke = g.getStroke();
		g.setStroke(RIBBON_EDGE);
		// one piece per step, so the fade is smooth (neighbouring pieces share their edges)
		for (int start = 0; start < n - 1; start++)
		{
			float k = clamp((ribbon.get(start)[4] + ribbon.get(start + 1)[4]) * 0.5f / trailSeconds, 0f, 1f);
			float a = (1f - k) * trailStrength();
			if (a <= 0f)
			{
				continue;
			}
			// the whole ribbon, tip to heel
			ribbonPiece(start, start + 1, tip, 0f);
			g.setColor(withAlpha(style.getGlow(), 0.2f * a));
			g.fill(path);
			// brighter towards the tip, where the blade moves fastest (two soft steps, no hard line)
			ribbonPiece(start, start + 1, tip, 0.35f);
			g.setColor(withAlpha(bright, 0.08f * a));
			g.fill(path);
			ribbonPiece(start, start + 1, tip, 0.7f);
			g.setColor(withAlpha(bright, 0.08f * a));
			g.fill(path);
		}
		// and a fine bright edge along the tip's path, in a few long lines (thin, so the steps don't show)
		int per = Math.max(1, (n - 1 + chunks - 1) / chunks);
		for (int start = 0; start < n - 1; start += per)
		{
			int end = Math.min(n - 1, start + per);
			float k = clamp(ribbon.get((start + end) / 2)[4] / trailSeconds, 0f, 1f);
			float a = (1f - k) * trailStrength();
			if (a <= 0f)
			{
				continue;
			}
			path.reset();
			path.moveTo(ribbon.get(start)[tip], ribbon.get(start)[tip + 1]);
			for (int i = start + 1; i <= end; i++)
			{
				path.lineTo(ribbon.get(i)[tip], ribbon.get(i)[tip + 1]);
			}
			g.setColor(withAlpha(style.getCore(), 0.35f * a));
			g.draw(path);
		}
		g.setStroke(oldStroke);
	}

	/**
	 * One piece of the ribbon into {@link #path}: along the tip's path ({@code tip} is where the
	 * tip's x is in each point, 0 or 2), and back along a line {@code from} of the way from the
	 * heel to the tip (0 = the heel itself).
	 */
	private void ribbonPiece(int start, int end, int tip, float from)
	{
		int heel = 2 - tip;
		path.reset();
		path.moveTo(ribbon.get(start)[tip], ribbon.get(start)[tip + 1]);
		for (int i = start + 1; i <= end; i++)
		{
			path.lineTo(ribbon.get(i)[tip], ribbon.get(i)[tip + 1]);
		}
		for (int i = end; i >= start; i--)
		{
			float[] r = ribbon.get(i);
			path.lineTo(r[heel] + (r[tip] - r[heel]) * from, r[heel + 1] + (r[tip + 1] - r[heel + 1]) * from);
		}
		path.closePath();
	}

	private static Color mixColor(Color from, Color to, float t)
	{
		return new Color(
			Math.round(from.getRed() + (to.getRed() - from.getRed()) * t),
			Math.round(from.getGreen() + (to.getGreen() - from.getGreen()) * t),
			Math.round(from.getBlue() + (to.getBlue() - from.getBlue()) * t),
			from.getAlpha());
	}

	/** Bright sharp line with a glowing edge. */
	private void drawNeonTrail(Graphics2D g, Palette style, float scale)
	{
		Stroke oldStroke = g.getStroke();
		float[] prev = null;
		for (int i = 0; i < trailSize; i++)
		{
			float[] p = trail.get(i);
			if (prev != null)
			{
				float a = clamp(1f - p[2] / trailSeconds, 0f, 1f);
				line.setLine(prev[0], prev[1], p[0], p[1]);
				g.setStroke(new BasicStroke(7f * scale * a + 1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.setColor(withAlpha(style.getGlow(), 0.25f * a * trailStrength()));
				g.draw(line);
				g.setStroke(new BasicStroke(2.5f * scale * a + 0.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.setColor(withAlpha(style.getCore(), 0.6f * a * trailStrength()));
				g.draw(line);
			}
			prev = p;
		}
		g.setStroke(oldStroke);
	}

	/** The colour at {@code alpha}, times the colour's own opacity. */
	private static Color withAlpha(Color c, float alpha)
	{
		int a = Math.round(clamp(alpha, 0f, 1f) * c.getAlpha());
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
	}

	private static float clamp(float v, float lo, float hi)
	{
		return Math.max(lo, Math.min(hi, v));
	}

	private static int faceColor(int i, short[] unlit, int[] lit)
	{
		if (unlit != null && i < unlit.length)
		{
			return unlit[i] & 0xFFFF;
		}
		return lit[i];
	}

	/** The item id of the weapon the player holds (as shown), or -1. */
	static int equippedWeaponId(Player player)
	{
		PlayerComposition comp = player == null ? null : player.getPlayerComposition();
		if (comp == null)
		{
			return -1;
		}
		int raw = comp.getEquipmentIds()[KitType.WEAPON.getIndex()];
		return raw >= PlayerComposition.ITEM_OFFSET ? raw - PlayerComposition.ITEM_OFFSET : -1;
	}

	private Set<Integer> targetColors(int weaponId, WeaponSetup setup)
	{
		if (weaponId != cachedWeaponId)
		{
			clearTrails();
			motion.clear();
			cachedWeaponId = weaponId;
			cachedWeaponColors = WeaponModel.inventoryColors(client, weaponId);
			cachedTargets = null;
		}
		if (setup.extraColors.isEmpty() && setup.ignoreColors.isEmpty())
		{
			return cachedWeaponColors;
		}
		// built once, not every frame: only a pick in the game changes it
		if (cachedTargets == null || !setup.extraColors.equals(cachedExtra) || !setup.ignoreColors.equals(cachedIgnore))
		{
			Set<Integer> set = new HashSet<>(cachedWeaponColors);
			set.addAll(setup.extraColors);
			set.removeAll(setup.ignoreColors);
			cachedTargets = set;
			cachedExtra = new ArrayList<>(setup.extraColors);
			cachedIgnore = new ArrayList<>(setup.ignoreColors);
		}
		return cachedTargets;
	}

	/** Every colour of the weapon itself, plus any extra ones: what picking can choose from. */
	private Set<Integer> pickSeeds(int weaponId, WeaponSetup setup)
	{
		targetColors(weaponId, setup);
		Set<Integer> set = new HashSet<>(cachedWeaponColors);
		set.addAll(setup.extraColors);
		return set;
	}

	/**
	 * Pick mode: finds the weapon part under the mouse, highlights it, tints the parts that glow,
	 * and says what a click will do. Like the effects, the highlights hide behind the body.
	 */
	private void drawPick(Graphics2D g, Model model, int faceCount, int[] f1, int[] f2, int[] f3,
		short[] unlit, int[] lit, int[] lit3, Set<Integer> glowing, boolean byFace, int blockStart)
	{
		net.runelite.api.Point mouse = client.getMouseCanvasPosition();
		int mx = mouse == null ? Integer.MIN_VALUE : mouse.getX();
		int my = mouse == null ? Integer.MIN_VALUE : mouse.getY();

		// what is really under the mouse: the front-most face of the whole character. Only if
		// that face belongs to the weapon is there a part to pick (not through the body).
		int hovered = -1;
		float nearest = Float.MAX_VALUE;
		boolean nearestIsWeapon = false;
		int nearestColor = -1;
		// and where the weapon is, depth-wise, for hiding the highlights behind the body
		double weaponDepth = 0;
		int weaponFaces = 0;
		int x0 = Integer.MAX_VALUE;
		int y0 = Integer.MAX_VALUE;
		int x1 = Integer.MIN_VALUE;
		int y1 = Integer.MIN_VALUE;
		for (int i = 0; i < faceCount; i++)
		{
			if (lit3 != null && lit3[i] == -2)
			{
				continue;
			}
			int a = f1[i];
			int b = f2[i];
			int c = f3[i];
			if (projY[a] == Integer.MIN_VALUE || projY[b] == Integer.MIN_VALUE || projY[c] == Integer.MIN_VALUE)
			{
				continue;
			}
			float d = (depth[a] + depth[b] + depth[c]) / 3f;
			boolean own = ownStamp[i] == frameStamp;
			if (own)
			{
				weaponDepth += d;
				weaponFaces++;
				x0 = Math.min(x0, Math.min(projX[a], Math.min(projX[b], projX[c])));
				x1 = Math.max(x1, Math.max(projX[a], Math.max(projX[b], projX[c])));
				y0 = Math.min(y0, Math.min(projY[a], Math.min(projY[b], projY[c])));
				y1 = Math.max(y1, Math.max(projY[a], Math.max(projY[b], projY[c])));
			}
			if (d < nearest && insideTriangle(mx, my, a, b, c))
			{
				nearest = d;
				nearestIsWeapon = own;
				nearestColor = faceColor(i, unlit, lit);
			}
		}
		if (nearestIsWeapon)
		{
			hovered = nearestColor;
		}
		pick.hoveredColor = hovered;
		// parts: the weapon's colours grouped like the 3D window does; collect the hovered part's shades
		// every weapon face's colour, repeats included (how common a shade is decides the anchors)
		List<Integer> weaponColors = new ArrayList<>();
		for (int i = 0; i < faceCount; i++)
		{
			if (ownStamp[i] == frameStamp)
			{
				weaponColors.add(faceColor(i, unlit, lit));
			}
		}
		WeaponSetup picking = pick.setup;
		Map<Integer, Integer> groups = picking != null ? ColorGroups.group(weaponColors, picking) : ColorGroups.group(weaponColors);
		int hoveredPart = hovered < 0 ? -1 : groups.getOrDefault(hovered, -1);
		Set<Integer> partShades = new HashSet<>();
		boolean partGlows = false;
		if (hoveredPart >= 0)
		{
			for (Map.Entry<Integer, Integer> e : groups.entrySet())
			{
				if (e.getValue() == hoveredPart)
				{
					partShades.add(e.getKey());
					partGlows |= !byFace && glowing.contains(e.getKey());
				}
			}
		}
		pick.hoveredColors = partShades;
		// with picked faces, a click switches exactly the hovered part's faces on the weapon
		List<Integer> partFaces = new ArrayList<>();
		if (byFace && !partShades.isEmpty())
		{
			for (int i = 0; i < faceCount; i++)
			{
				if (ownStamp[i] == frameStamp && partShades.contains(faceColor(i, unlit, lit)))
				{
					partFaces.add(i - blockStart);
					partGlows |= faceGlow[i];
				}
			}
		}
		pick.byFace = byFace;
		pick.hoveredFaces = partFaces;

		if (weaponFaces > 0)
		{
			drawPickHighlights(g, model, faceCount, f1, f2, f3, unlit, lit, lit3, glowing, byFace, partShades,
				(float) (weaponDepth / weaponFaces), x0, y0, x1, y1);
		}

		String hint;
		if (hovered < 0)
		{
			hint = "Hover over your weapon";
		}
		else if (pick.addMode)
		{
			hint = partGlows ? "Already glows" : "Click to make it glow";
		}
		else
		{
			hint = partGlows ? "Click to turn it off" : "Already off";
		}
		int tx = mouse == null ? client.getViewportXOffset() + 8 : mx + 14;
		int ty = mouse == null ? client.getViewportYOffset() + 20 : my + 4;
		g.setColor(Color.BLACK);
		g.drawString(hint, tx + 1, ty + 1);
		g.setColor(hovered < 0 ? Color.WHITE : new Color(255, 220, 80));
		g.drawString(hint, tx, ty);
	}

	/** Draws the pick tints on the effect layer, then cuts the body in front of the weapon out. */
	private void drawPickHighlights(Graphics2D g, Model model, int faceCount, int[] f1, int[] f2, int[] f3,
		short[] unlit, int[] lit, int[] lit3, Set<Integer> glowing, boolean byFace, Set<Integer> hoveredShades, float weaponDepth,
		int x0, int y0, int x1, int y1)
	{
		int vx0 = client.getViewportXOffset();
		int vy0 = client.getViewportYOffset();
		int bx = Math.max(vx0, x0 - 1);
		int by = Math.max(vy0, y0 - 1);
		int bx1 = Math.min(vx0 + client.getViewportWidth(), x1 + 1);
		int by1 = Math.min(vy0 + client.getViewportHeight(), y1 + 1);
		int w = bx1 - bx;
		int h = by1 - by;
		if (w <= 0 || h <= 0)
		{
			return;
		}
		if (layer == null || layer.getWidth() < w || layer.getHeight() < h)
		{
			layer = new BufferedImage(Math.max(w, layer == null ? 0 : layer.getWidth()),
				Math.max(h, layer == null ? 0 : layer.getHeight()), BufferedImage.TYPE_INT_ARGB_PRE);
		}

		Color hoverFill = new Color(255, 220, 80, 110);
		Color glowFill = new Color(80, 230, 80, 70);
		Graphics2D lg = layer.createGraphics();
		try
		{
			lg.setComposite(AlphaComposite.Clear);
			lg.fillRect(0, 0, w, h);
			lg.setComposite(AlphaComposite.SrcOver);
			lg.translate(-bx, -by);
			for (int i = 0; i < faceCount; i++)
			{
				if (ownStamp[i] != frameStamp || (lit3 != null && lit3[i] == -2))
				{
					continue;
				}
				int a = f1[i];
				int b = f2[i];
				int c = f3[i];
				if (projY[a] == Integer.MIN_VALUE || projY[b] == Integer.MIN_VALUE || projY[c] == Integer.MIN_VALUE)
				{
					continue;
				}
				int color = faceColor(i, unlit, lit);
				boolean isHovered = hoveredShades.contains(color);
				if (!isHovered && !(byFace ? faceGlow[i] : glowing.contains(color)))
				{
					continue;
				}
				triangle.reset();
				triangle.addPoint(projX[a], projY[a]);
				triangle.addPoint(projX[b], projY[b]);
				triangle.addPoint(projX[c], projY[c]);
				lg.setColor(isHovered ? hoverFill : glowFill);
				lg.fill(triangle);
			}
			eraseBodyInFront(model, bx, by, bx1, by1, weaponDepth);
		}
		finally
		{
			lg.dispose();
		}
		g.drawImage(layer, bx, by, bx1, by1, 0, 0, w, h, null);
	}

	private boolean insideTriangle(int px, int py, int a, int b, int c)
	{
		// squashed faces (all corners on one line) would otherwise count as hit everywhere
		long area = (long) (projX[b] - projX[a]) * (projY[c] - projY[a]) - (long) (projY[b] - projY[a]) * (projX[c] - projX[a]);
		if (area == 0)
		{
			return false;
		}
		long d1 = (long) (px - projX[b]) * (projY[a] - projY[b]) - (long) (projX[a] - projX[b]) * (py - projY[b]);
		long d2 = (long) (px - projX[c]) * (projY[b] - projY[c]) - (long) (projX[b] - projX[c]) * (py - projY[c]);
		long d3 = (long) (px - projX[a]) * (projY[c] - projY[a]) - (long) (projX[c] - projX[a]) * (py - projY[a]);
		boolean neg = d1 < 0 || d2 < 0 || d3 < 0;
		boolean pos = d1 > 0 || d2 > 0 || d3 > 0;
		return !(neg && pos);
	}

	static Color hslToColor(int packed)
	{
		short hsl = (short) packed;
		float h = JagexColor.unpackHue(hsl) / 64f + 1f / 128f;
		float s = JagexColor.unpackSaturation(hsl) / 8f + 1f / 16f;
		float l = JagexColor.unpackLuminance(hsl) / 128f;
		float q = l < 0.5f ? l * (1 + s) : l + s - l * s;
		float p = 2 * l - q;
		return new Color(hue(p, q, h + 1f / 3f), hue(p, q, h), hue(p, q, h - 1f / 3f));
	}

	private static float hue(float p, float q, float t)
	{
		if (t < 0)
		{
			t += 1;
		}
		if (t > 1)
		{
			t -= 1;
		}
		float v;
		if (t < 1f / 6f)
		{
			v = p + (q - p) * 6 * t;
		}
		else if (t < 0.5f)
		{
			v = q;
		}
		else if (t < 2f / 3f)
		{
			v = p + (q - p) * (2f / 3f - t) * 6;
		}
		else
		{
			v = p;
		}
		return Math.max(0f, Math.min(1f, v));
	}
}
