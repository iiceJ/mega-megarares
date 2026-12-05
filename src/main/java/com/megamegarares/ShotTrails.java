package com.megamegarares;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Projectile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.SpotanimID;

/**
 * A streak of light behind each arrow or spell you shoot with a megarare that shoots (the
 * Twisted bow, Tumeken's shadow). Only your own shots. Drawn like the soft weapon trail: a few
 * see-through bands on top of each other, pointed at the shot like a tracer, then thinner and
 * fainter towards the tail. Client thread.
 */
final class ShotTrails
{
	/** Band widths in game units (a tile is 128), widest first; the last one is the bright core. */
	private static final float[] WIDTHS = {26f, 14f, 5f};
	private static final float[] ALPHAS = {0.10f, 0.16f, 0.5f};
	/** The light around the shot itself: widths in game units, widest first, and opacities. */
	private static final float[] GLOW_WIDTHS = {34f, 18f, 8f};
	private static final float[] GLOW_ALPHAS = {0.12f, 0.2f, 0.35f};
	/** Radius of the soft halo around the arrowhead, in game units. */
	private static final float HEAD_HALO = 24f;
	/** Pointed at the shot, like a tracer: full width after this much of its length. */
	private static final float HEAD_TAPER = 0.25f;
	/** A new point once the shot has moved this far (game units); otherwise the head point moves along. */
	private static final float STEP = 8f;

	private static final class Shot
	{
		/** {x, y, height, age in seconds}, newest first. */
		final ArrayDeque<float[]> points = new ArrayDeque<>();
		/** Fired by you; decided once, when it first shows up (you may run on while it flies). */
		boolean mine;
		/** Still in the game's list of projectiles. */
		boolean inGame;
		/** Still in the game (waiting at the start or in the air). */
		boolean flying;
		boolean launched;
	}

	/**
	 * After claiming a shot, how long until the next one can be yours, in game cycles (50 a second):
	 * three and a half ticks, under the fastest bow speed of four.
	 */
	private static final int NEXT_SHOT = 105;

	/**
	 * Could be yours. Real arrows and spells don't name who fired them, so: one your weapon can
	 * fire, fired from where you are or a tile or two away (when running, you may have moved on
	 * before it shows up), while you're attacking, at what you're attacking. A boss's attack is
	 * never one of your weapon's shots and never flies at what you attack, so it never gets a trail.
	 */
	private static boolean couldBeMine(Projectile p, Player player, WorldPoint here, String kind)
	{
		WorldPoint from = p.getSourcePoint();
		if (!firedBy(kind, p.getId()) || here == null || from == null || from.getPlane() != here.getPlane()
			|| from.distanceTo2D(here) > 2 || player.getAnimation() == -1 || p.getRemainingCycles() <= 0)
		{
			return false;
		}
		Actor target = p.getTargetActor();
		return target != null && target == player.getInteracting();
	}

	/**
	 * Whether a projectile is one this megarare fires: the arrows a Twisted bow can shoot, or
	 * Tumeken's shadow's spell. A fixed list, never set by players.
	 */
	private static boolean firedBy(String kind, int projectile)
	{
		if ("spells".equals(kind))
		{
			return projectile == SpotanimID.TUMEKENS_SHADOW_TRAVEL;
		}
		if (!"arrows".equals(kind))
		{
			return false;
		}
		switch (projectile)
		{
			case SpotanimID.BRONZE_ARROW_TRAVEL:
			case SpotanimID.IRON_ARROW_TRAVEL:
			case SpotanimID.STEEL_ARROW_TRAVEL:
			case SpotanimID.MITHRIL_ARROW_TRAVEL:
			case SpotanimID.ADAMANT_ARROW_TRAVEL:
			case SpotanimID.RUNE_ARROW_TRAVEL:
			case SpotanimID.AMETHYST_ARROW_TRAVEL:
			// dragon arrows from a Twisted bow
			case SpotanimID.II_DRAGON_ARROW_NORMAL_PROJANIM:
				return true;
			default:
				return false;
		}
	}

	private final Map<Projectile, Shot> shots = new IdentityHashMap<>();
	/** This frame's {@link #draw} asked the game for a shot's model. */
	private boolean usedModel;
	private final Bands bands = new Bands();
	private float seconds = 0.25f;
	private float strength = 1f;
	/** How many of your shots were fired this frame. */
	private int launches;
	/** Where each of them was fired from (the first few): {x, y, height}. */
	private final float[][] launchPoints = new float[4][3];
	private Palette colors;
	/** The game cycle you last fired a shot that didn't name its shooter. */
	private int lastClaim = Integer.MIN_VALUE / 2;
	private final List<Projectile> fresh = new ArrayList<>();

	private final Path2D.Float shape = new Path2D.Float();
	/** The shot's outline on screen, which its light is drawn around. */
	private final Path2D.Float outline = new Path2D.Float();
	private final Ellipse2D.Float halo = new Ellipse2D.Float();
	private int[] modelX = new int[0];
	private int[] modelY = new int[0];
	/** The shot's corners on screen, as sortable keys; then its outline's corners. */
	private long[] corners = new long[0];
	private int[] hullX = new int[0];
	private int[] hullY = new int[0];
	/** Added to screen coordinates so they sort as positive numbers. */
	private static final long KEY_OFFSET = 1L << 30;
	private float[] bufX = new float[0];
	private float[] bufY = new float[0];
	private float[] bufZ = new float[0];
	private int[] outX = new int[0];
	private int[] outY = new int[0];

	void clear()
	{
		shots.clear();
		launches = 0;
	}

	/** How many of your shots were fired since the last update. */
	int launches()
	{
		return launches;
	}

	/** Where shot {@code i} of this frame's {@link #launches()} was fired from: {x, y, height}. */
	float[] launchPoint(int i)
	{
		return launchPoints[Math.min(i, launchPoints.length - 1)];
	}

	/**
	 * Follows your shots in flight and ages their trails.
	 *
	 * @param shooter the held megarare if its shot trail is on, else null (trails in the air fade out)
	 */
	void update(Client client, Player player, WeaponSetup shooter, boolean trails, Palette palette, float dt)
	{
		launches = 0;
		for (Shot s : shots.values())
		{
			s.flying = false;
			s.inGame = false;
		}
		if (shooter != null)
		{
			seconds = shooter.trailLength / 1000f;
			strength = shooter.trailStrength / 100f;
			colors = palette;
			int cycle = client.getGameCycle();
			claimNew(client, player, cycle, shooter.shots());
			for (Projectile p : client.getProjectiles())
			{
				Shot s = shots.get(p);
				s.inGame = true;
				if (!s.mine)
				{
					continue;
				}
				if (p.getRemainingCycles() <= 0)
				{
					// landed
					continue;
				}
				s.flying = true;
				if (cycle < p.getStartCycle())
				{
					// not launched yet: it waits at the start
					continue;
				}
				float x = (float) p.getX();
				float y = (float) p.getY();
				float z = (float) p.getZ();
				if (!s.launched)
				{
					// just fired
					s.launched = true;
					if (launches < launchPoints.length)
					{
						launchPoints[launches][0] = x;
						launchPoints[launches][1] = y;
						launchPoints[launches][2] = z;
					}
					launches++;
				}
				if (!trails)
				{
					continue;
				}
				float[] head = s.points.peekFirst();
				if (head == null || s.points.size() < 2 || dist2(head, x, y, z) >= STEP * STEP)
				{
					s.points.addFirst(new float[]{x, y, z, 0f});
				}
				else
				{
					// keep the trail touching the shot between points
					head[0] = x;
					head[1] = y;
					head[2] = z;
					head[3] = 0f;
				}
			}
		}

		Iterator<Shot> it = shots.values().iterator();
		while (it.hasNext())
		{
			Shot s = it.next();
			for (float[] p : s.points)
			{
				p[3] += dt;
			}
			while (!s.points.isEmpty() && s.points.peekLast()[3] > seconds)
			{
				s.points.removeLast();
			}
			if (!s.inGame && s.points.isEmpty())
			{
				it.remove();
			}
		}
	}

	/**
	 * Decides for every projectile that just showed up whether it's yours. One that names its
	 * shooter is easy. Of the others (real arrows and spells), one attack of yours fires one: so
	 * at most one is claimed, the nearest, and none again until your next attack could fire. With
	 * players stacked on your tile shooting the same thing at the same moment, the one claimed
	 * may be theirs, but it flies the same way yours does.
	 */
	private void claimNew(Client client, Player player, int cycle, String kind)
	{
		fresh.clear();
		for (Projectile p : client.getProjectiles())
		{
			if (shots.containsKey(p))
			{
				continue;
			}
			Shot s = new Shot();
			shots.put(p, s);
			Actor source = p.getSourceActor();
			if (source != null)
			{
				s.mine = source == player;
			}
			else
			{
				fresh.add(p);
			}
		}
		if (fresh.isEmpty() || cycle - lastClaim < NEXT_SHOT)
		{
			return;
		}
		WorldPoint here = player.getWorldLocation();
		Projectile best = null;
		int bestDist = Integer.MAX_VALUE;
		for (Projectile p : fresh)
		{
			if (couldBeMine(p, player, here, kind))
			{
				int d = p.getSourcePoint().distanceTo2D(here);
				if (d < bestDist)
				{
					best = p;
					bestDist = d;
				}
			}
		}
		if (best != null)
		{
			shots.get(best).mine = true;
			lastClaim = cycle;
		}
	}

	/**
	 * Draws your shots' trails and glow.
	 *
	 * @return true if it asked the game for a shot's model: the game builds models into the same
	 *         scratch copy, so a character model fetched before this one is now overwritten
	 */
	boolean draw(Graphics2D g, Client client, WorldView wv)
	{
		usedModel = false;
		if (shots.isEmpty() || colors == null)
		{
			return usedModel;
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		Stroke oldStroke = g.getStroke();
		for (Map.Entry<Projectile, Shot> e : shots.entrySet())
		{
			Shot s = e.getValue();
			int n = s.points.size();
			if (!s.mine || n < 1)
			{
				continue;
			}
			// every point, plus one above the head to measure how big a game unit is on screen there
			ensure(n + 1);
			int i = 0;
			for (float[] p : s.points)
			{
				bufX[i] = p[0];
				bufY[i] = p[1];
				bufZ[i] = p[2];
				i++;
			}
			bufX[n] = bufX[0];
			bufY[n] = bufY[0];
			bufZ[n] = bufZ[0] - 64f;
			Perspective.modelToCanvas(client, wv, n + 1, 0, 0, 0, 0, bufX, bufY, bufZ, outX, outY);
			if (outY[0] == Integer.MIN_VALUE || outY[n] == Integer.MIN_VALUE)
			{
				continue;
			}
			float unit = (float) Math.hypot(outX[n] - outX[0], outY[n] - outY[0]) / 64f;
			if (n > 1)
			{
				drawShot(g, s, n, unit);
			}
			if (s.flying && s.launched)
			{
				// which way it flies on screen, to find its head (none until it has moved)
				float dirX = n > 1 && outY[1] != Integer.MIN_VALUE ? outX[0] - outX[1] : 0f;
				float dirY = n > 1 && outY[1] != Integer.MIN_VALUE ? outY[0] - outY[1] : 0f;
				drawGlow(g, client, wv, e.getKey(), unit, dirX, dirY);
			}
		}
		g.setStroke(oldStroke);
		return usedModel;
	}

	/**
	 * The arrow (or spell) itself glows: a soft light around its own shape and a bright core.
	 * All its faces make one shape, so the light is even where faces overlap.
	 */
	private void drawGlow(Graphics2D g, Client client, WorldView wv, Projectile p, float unit, float dirX, float dirY)
	{
		Model m = p.getModel();
		usedModel = true;
		if (m == null)
		{
			return;
		}
		int verts = m.getVerticesCount();
		int faces = m.getFaceCount();
		if (modelX.length < verts)
		{
			modelX = new int[verts];
			modelY = new int[verts];
		}
		Perspective.modelToCanvas(client, wv, verts, (int) p.getX(), (int) p.getY(), (int) p.getZ(),
			p.getOrientation() & 2047, m.getVerticesX(), m.getVerticesZ(), m.getVerticesY(), modelX, modelY);
		int[] f1 = m.getFaceIndices1();
		int[] f2 = m.getFaceIndices2();
		int[] f3 = m.getFaceIndices3();
		int[] lit3 = m.getFaceColors3();
		if (corners.length < faces * 3)
		{
			corners = new long[faces * 3];
			hullX = new int[faces * 3 + 1];
			hullY = new int[faces * 3 + 1];
		}
		shape.reset();
		int count = 0;
		for (int i = 0; i < faces; i++)
		{
			int a = f1[i];
			int b = f2[i];
			int c = f3[i];
			if ((lit3 != null && lit3[i] == -2)
				|| modelY[a] == Integer.MIN_VALUE || modelY[b] == Integer.MIN_VALUE || modelY[c] == Integer.MIN_VALUE)
			{
				continue;
			}
			shape.moveTo(modelX[a], modelY[a]);
			shape.lineTo(modelX[b], modelY[b]);
			shape.lineTo(modelX[c], modelY[c]);
			shape.closePath();
			corners[count++] = key(modelX[a], modelY[a]);
			corners[count++] = key(modelX[b], modelY[b]);
			corners[count++] = key(modelX[c], modelY[c]);
		}
		if (count == 0)
		{
			return;
		}
		// The light goes around the outline, not around every face: a spell is hundreds of faces,
		// and drawing wide round lines around each of them cost frames.
		int corner = outline(count);
		outline.reset();
		outline.moveTo(hullX[0], hullY[0]);
		// the head: the corner furthest along the way it flies
		float best = -Float.MAX_VALUE;
		int headX = hullX[0];
		int headY = hullY[0];
		for (int i = 0; i < corner; i++)
		{
			if (i > 0)
			{
				outline.lineTo(hullX[i], hullY[i]);
			}
			float along = hullX[i] * dirX + hullY[i] * dirY;
			if (along > best)
			{
				best = along;
				headX = hullX[i];
				headY = hullY[i];
			}
		}
		outline.closePath();
		for (int band = 0; band < GLOW_WIDTHS.length; band++)
		{
			g.setStroke(new BasicStroke(Math.max(1f, GLOW_WIDTHS[band] * unit), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(EmberFx.withAlpha(colors.getGlow(), GLOW_ALPHAS[band] * strength));
			g.draw(outline);
		}
		g.setColor(EmberFx.withAlpha(colors.getCore(), 0.55f * strength));
		g.fill(shape);

		// a soft halo around the arrowhead, fading out to nothing at its edge
		if (dirX != 0f || dirY != 0f)
		{
			float r = Math.max(3f, HEAD_HALO * unit);
			Color glow = colors.getGlow();
			Color core = colors.getCore();
			g.setPaint(new RadialGradientPaint(headX, headY, r, new float[]{0f, 0.35f, 1f}, new Color[]{
				EmberFx.withAlpha(core, 0.6f * strength),
				EmberFx.withAlpha(glow, 0.3f * strength),
				EmberFx.withAlpha(glow, 0f)}));
			halo.setFrame(headX - r, headY - r, r * 2, r * 2);
			g.fill(halo);
		}
	}

	private static long key(int x, int y)
	{
		return (x + KEY_OFFSET) << 32 | (y + KEY_OFFSET);
	}

	/**
	 * The outline around the first {@code count} {@link #corners} (their convex hull), going round,
	 * into {@link #hullX} / {@link #hullY}.
	 *
	 * @return how many corners the outline has
	 */
	private int outline(int count)
	{
		Arrays.sort(corners, 0, count);
		int k = 0;
		// lower half, left to right, then upper half back
		for (int i = 0; i < count; i++)
		{
			k = addCorner(corners[i], k, 2);
		}
		for (int i = count - 2, lower = k + 1; i >= 0; i--)
		{
			k = addCorner(corners[i], k, lower);
		}
		// the last corner is the first one again
		return Math.max(1, k - 1);
	}

	private int addCorner(long key, int k, int keep)
	{
		int x = (int) ((key >> 32) - KEY_OFFSET);
		int y = (int) ((key & 0xFFFFFFFFL) - KEY_OFFSET);
		while (k >= keep)
		{
			long cross = (long) (hullX[k - 1] - hullX[k - 2]) * (y - hullY[k - 2])
				- (long) (hullY[k - 1] - hullY[k - 2]) * (x - hullX[k - 2]);
			if (cross > 0)
			{
				break;
			}
			k--;
		}
		hullX[k] = x;
		hullY[k] = y;
		return k + 1;
	}

	private void drawShot(Graphics2D g, Shot s, int n, float unit)
	{
		bands.ensure(n);
		int i = 0;
		int kept = 0;
		for (float[] p : s.points)
		{
			if (outY[i] == Integer.MIN_VALUE)
			{
				// behind the camera: the trail stops there
				break;
			}
			bands.x[i] = outX[i];
			bands.y[i] = outY[i];
			bands.k[i] = Math.min(1f, p[3] / seconds);
			i++;
			kept = i;
		}
		bands.prepare(kept);
		for (int band = 0; band < WIDTHS.length; band++)
		{
			// thinner towards the tail
			Color color = band == WIDTHS.length - 1 ? colors.getCore() : colors.getGlow();
			bands.band(g, Math.max(0.5f, WIDTHS[band] * unit / 2f), 0.4f, HEAD_TAPER, color, ALPHAS[band] * strength);
		}
	}

	private void ensure(int n)
	{
		if (bufX.length < n)
		{
			int size = Math.max(n, bufX.length * 2);
			bufX = new float[size];
			bufY = new float[size];
			bufZ = new float[size];
			outX = new int[size];
			outY = new int[size];
		}
	}

	private static float dist2(float[] p, float x, float y, float z)
	{
		float dx = p[0] - x;
		float dy = p[1] - y;
		float dz = p[2] - z;
		return dx * dx + dy * dy + dz * dz;
	}
}
