package com.megamegarares;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;

/**
 * Draws a trail as see-through bands that change width and fade smoothly along their length.
 * Each step between two points is its own four-sided piece, and neighbouring pieces share their
 * edge exactly: no overlaps (which would show as beads) and no jumps in width or brightness
 * (which would show as steps).
 *
 * <p>Fill {@link #x}, {@link #y} and {@link #k} for {@code n} points (newest first), call
 * {@link #prepare}, then {@link #band} once per band.
 */
final class Bands
{
	/** Screen points, newest first. */
	float[] x = new float[0];
	float[] y = new float[0];
	/** How far each point has faded: 0 is new, 1 is gone. */
	float[] k = new float[0];

	private float[] nx = new float[0];
	private float[] ny = new float[0];
	private int n;

	/** Number of fade levels. Pieces at the same level are drawn together. */
	private static final int LEVELS = 16;
	private final Path2D.Float[] levels = new Path2D.Float[LEVELS + 1];

	private static float taper(float k, float headTaper)
	{
		return headTaper <= 0f || k >= headTaper ? 1f : 0.15f + 0.85f * k / headTaper;
	}

	void ensure(int size)
	{
		if (x.length < size)
		{
			int s = Math.max(size, x.length * 2);
			x = new float[s];
			y = new float[s];
			k = new float[s];
			nx = new float[s];
			ny = new float[s];
		}
	}

	/** Works out the sideways direction at every point (shared by all bands). */
	void prepare(int count)
	{
		n = count;
		float lastX = 0f;
		float lastY = 1f;
		for (int i = 0; i < n; i++)
		{
			int a = Math.max(0, i - 1);
			int b = Math.min(n - 1, i + 1);
			float tx = x[b] - x[a];
			float ty = y[b] - y[a];
			float len = (float) Math.sqrt(tx * tx + ty * ty);
			if (len > 1e-3f)
			{
				lastX = -ty / len;
				lastY = tx / len;
			}
			// standing still: keep the last direction
			nx[i] = lastX;
			ny[i] = lastY;
		}
	}

	/**
	 * One band.
	 *
	 * @param halfWidth half its width at the newest point, in pixels
	 * @param endWidth  its width once faded, relative to the newest point (1 = the same)
	 * @param alpha     its opacity at the newest point; it fades to nothing with age
	 */
	void band(Graphics2D g, float halfWidth, float endWidth, Color color, float alpha)
	{
		band(g, halfWidth, endWidth, 0f, color, alpha);
	}

	/**
	 * Draws one band. It starts as a point and reaches full width once it has faded
	 * {@code headTaper} of the way (0 = no point).
	 */
	void band(Graphics2D g, float halfWidth, float endWidth, float headTaper, Color color, float alpha)
	{
		if (alpha <= 0f)
		{
			return;
		}
		for (Path2D.Float level : levels)
		{
			if (level != null)
			{
				level.reset();
			}
		}
		for (int i = 0; i < n - 1; i++)
		{
			float ka = k[i];
			if (ka >= 1f)
			{
				break;
			}
			float kb = Math.min(1f, k[i + 1]);
			float a = alpha * (1f - (ka + kb) * 0.5f);
			if (a <= 0.002f)
			{
				continue;
			}
			int level = Math.max(1, Math.round(a / alpha * LEVELS));
			if (levels[level] == null)
			{
				levels[level] = new Path2D.Float();
			}
			Path2D.Float path = levels[level];
			float wa = halfWidth * (1f + (endWidth - 1f) * ka) * taper(ka, headTaper);
			float wb = halfWidth * (1f + (endWidth - 1f) * kb) * taper(kb, headTaper);
			float x0 = x[i] + nx[i] * wa;
			float y0 = y[i] + ny[i] * wa;
			float x1 = x[i + 1] + nx[i + 1] * wb;
			float y1 = y[i + 1] + ny[i + 1] * wb;
			float x2 = x[i + 1] - nx[i + 1] * wb;
			float y2 = y[i + 1] - ny[i + 1] * wb;
			float x3 = x[i] - nx[i] * wa;
			float y3 = y[i] - ny[i] * wa;
			// same winding for every piece, so overlaps don't leave holes
			path.moveTo(x0, y0);
			if ((x2 - x0) * (y3 - y1) - (y2 - y0) * (x3 - x1) >= 0f)
			{
				path.lineTo(x1, y1);
				path.lineTo(x2, y2);
				path.lineTo(x3, y3);
			}
			else
			{
				path.lineTo(x3, y3);
				path.lineTo(x2, y2);
				path.lineTo(x1, y1);
			}
			path.closePath();
		}
		for (int level = 1; level <= LEVELS; level++)
		{
			Path2D.Float path = levels[level];
			if (path != null && path.getCurrentPoint() != null)
			{
				g.setColor(EmberFx.withAlpha(color, alpha * level / LEVELS));
				g.fill(path);
			}
		}
	}
}
