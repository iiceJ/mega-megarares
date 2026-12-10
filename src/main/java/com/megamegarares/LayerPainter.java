package com.megamegarares;

import java.awt.Color;

/** Draws small particles (lines and dots) straight into the effect layer, with smooth edges. */
final class LayerPainter
{
	private static final float PI = (float) Math.PI;

	private int[] px;
	private int stride;
	private int originX;
	private int originY;
	private int w;
	private int h;

	/** Start drawing into these pixels. The layer's top-left is at (originX, originY) on screen. */
	void begin(int[] px, int stride, int originX, int originY, int w, int h)
	{
		this.px = px;
		this.stride = stride;
		this.originX = originX;
		this.originY = originY;
		this.w = w;
		this.h = h;
	}

	/** A dot {@code diameter} pixels across, like filling a circle. */
	void dot(float x, float y, float diameter, Color color, float alpha)
	{
		shape(x, y, x, y, diameter, color, alpha);
	}

	/** A line {@code width} pixels wide with round ends. */
	void line(float x0, float y0, float x1, float y1, float width, Color color, float alpha)
	{
		// snap the ends to pixel centres, like Java2D does
		shape(snap(x0), snap(y0), snap(x1), snap(y1), width, color, alpha);
	}

	private static float snap(float v)
	{
		return (float) Math.floor(v) + 0.5f;
	}

	/** A round-capped line, or a dot when both ends are the same, at exactly these points. */
	private void shape(float x0, float y0, float x1, float y1, float width, Color color, float alpha)
	{
		float opacity = Math.max(0f, Math.min(1f, alpha)) * color.getAlpha() / 255f;
		x0 -= originX;
		y0 -= originY;
		x1 -= originX;
		y1 -= originY;
		float r = width / 2f;
		float dx = x1 - x0;
		float dy = y1 - y0;
		float len2 = dx * dx + dy * dy;
		float length = (float) Math.sqrt(len2);
		if (r < 0.5f)
		{
			thin(x0, y0, dx, dy, length, r, opacity, color);
			return;
		}
		// the soft edge adds a little light: dim thin shapes to match their real size
		float fit = (2f * r * length + PI * r * r) / (2f * r * length + PI * (r * r + 1f / 12f));
		float solid = Math.max(0f, Math.min(1f, r - 0.5f));
		opacity *= fit + (1f - fit) * solid;
		if (opacity * 255f < 0.5f)
		{
			return;
		}
		int minX = Math.max(0, (int) Math.floor(Math.min(x0, x1) - r - 0.5f));
		int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(x0, x1) + r + 0.5f));
		int minY = Math.max(0, (int) Math.floor(Math.min(y0, y1) - r - 0.5f));
		int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(y0, y1) + r + 0.5f));
		if (minX > maxX || minY > maxY)
		{
			return;
		}
		float inv = len2 > 1e-6f ? 1f / len2 : 0f;
		int cr = color.getRed();
		int cg = color.getGreen();
		int cb = color.getBlue();
		for (int y = minY; y <= maxY; y++)
		{
			float py = y + 0.5f - y0;
			int row = y * stride;
			for (int x = minX; x <= maxX; x++)
			{
				float pxx = x + 0.5f - x0;
				// how much of this pixel the line covers
				float t = Math.max(0f, Math.min(1f, (pxx * dx + py * dy) * inv));
				float ex = pxx - t * dx;
				float ey = py - t * dy;
				float cover = r + 0.5f - (float) Math.sqrt(ex * ex + ey * ey);
				if (cover <= 0f)
				{
					continue;
				}
				int sa = (int) ((cover >= 1f ? 1f : cover) * opacity * 255f + 0.5f);
				if (sa == 0)
				{
					continue;
				}
				put(row + x, sa, cr, cg, cb);
			}
		}
	}

	/** A line or dot thinner than a pixel: split into tiny pieces that light the pixels they cover. */
	private void thin(float x0, float y0, float dx, float dy, float length, float r, float opacity, Color color)
	{
		int pieces = Math.max(1, (int) Math.ceil(length * 2f));
		float area = (2f * r * length + PI * r * r) / pieces;
		if (area * opacity * 255f < 0.5f)
		{
			return;
		}
		float half = (float) Math.sqrt(area) / 2f;
		int cr = color.getRed();
		int cg = color.getGreen();
		int cb = color.getBlue();
		for (int i = 0; i < pieces; i++)
		{
			float t = (i + 0.5f) / pieces;
			float cx = x0 + dx * t;
			float cy = y0 + dy * t;
			float left = cx - half;
			float right = cx + half;
			float top = cy - half;
			float bottom = cy + half;
			int minX = Math.max(0, (int) Math.floor(left));
			int maxX = Math.min(w - 1, (int) Math.floor(right));
			int minY = Math.max(0, (int) Math.floor(top));
			int maxY = Math.min(h - 1, (int) Math.floor(bottom));
			for (int y = minY; y <= maxY; y++)
			{
				float over = Math.min(bottom, y + 1f) - Math.max(top, y);
				int row = y * stride;
				for (int x = minX; x <= maxX; x++)
				{
					float cover = over * (Math.min(right, x + 1f) - Math.max(left, x));
					int sa = (int) (cover * opacity * 255f + 0.5f);
					if (sa > 0)
					{
						put(row + x, sa, cr, cg, cb);
					}
				}
			}
		}
	}

	/** Lays colour (cr, cg, cb) at opacity {@code sa} (0..255) over the pixel at {@code at}. */
	private void put(int at, int sa, int cr, int cg, int cb)
	{
		int d = px[at];
		int ours = sa << 24 | div255(cr * sa) << 16 | div255(cg * sa) << 8 | div255(cb * sa);
		if (d == 0)
		{
			px[at] = ours;
			return;
		}
		// blend over what's there, two channels at a time
		int keep = 255 - sa;
		int rb = (d & 0xFF00FF) * keep + 0x800080;
		rb = (rb + (rb >>> 8 & 0xFF00FF)) >>> 8 & 0xFF00FF;
		int ag = (d >>> 8 & 0xFF00FF) * keep + 0x800080;
		ag = ag + (ag >>> 8 & 0xFF00FF) & 0xFF00FF00;
		px[at] = ours + (ag | rb);
	}

	/** {@code v / 255}, rounded, for v from 0 to 255 * 255, without a division. */
	static int div255(int v)
	{
		v += 128;
		return (v + (v >> 8)) >> 8;
	}
}
