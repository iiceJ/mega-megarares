package com.megamegarares;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.util.Random;

/**
 * Spawning, motion and drawing for the four ember designs. Spawning and motion work on the
 * particle's sheet (see {@link Particle}) in pixels as they were at release; {@code scale} grows
 * with how big the weapon was on screen. Drawing uses the projected screen values.
 */
final class EmberFx
{
	private static final float TWO_PI = (float) (Math.PI * 2);
	private static final int WISP_POINTS = 10;
	private static final float WISP_STEP = 0.025f;

	private final Random random;
	private final Ellipse2D.Float ellipse = new Ellipse2D.Float();
	private final Line2D.Float line = new Line2D.Float();

	EmberFx(Random random)
	{
		this.random = random;
	}

	Particle spawn(EmberDesign design, float cx, float cy, float radius, float scale, float vx, float vy, float groundY)
	{
		Particle p = new Particle();
		p.design = design;
		p.scale = scale;
		p.seed = rnd() * 10f;

		// most designs are born around the weapon's edge
		float ang = rnd() * TWO_PI;
		float dist = radius * (0.5f + rnd() * 0.5f);
		p.x = cx + (float) Math.cos(ang) * dist;
		p.y = cy + (float) Math.sin(ang) * dist;

		switch (design)
		{
			case CINDERS:
				p.vx = vx * 0.25f + (float) Math.cos(ang) * 15f * scale + (rnd() - 0.5f) * 20f * scale;
				p.vy = vy * 0.25f - (25f + rnd() * 45f) * scale;
				p.maxLife = 0.5f + rnd() * 0.6f;
				p.size = (0.9f + rnd() * 0.9f) * scale;
				break;
			case WISPS:
				p.vx = vx * 0.15f + (rnd() - 0.5f) * 10f * scale;
				p.vy = vy * 0.15f - (12f + rnd() * 20f) * scale;
				p.maxLife = 0.9f + rnd() * 0.6f;
				p.size = (1.6f + rnd() * 1.2f) * scale;
				p.freq = 2.5f + rnd() * 2f;
				p.hist = new float[WISP_POINTS * 2];
				p.histS = new float[WISP_POINTS * 2];
				break;
			case FIREFLIES:
				p.vx = vx * 0.1f;
				p.vy = vy * 0.1f - 8f * scale;
				p.maxLife = 1.2f + rnd() * 1.2f;
				p.size = (0.45f + rnd() * 0.3f) * scale;
				p.rot = ang;
				p.freq = 3f + rnd() * 4f;
				break;
			case DRIPS:
			default:
				// from the underside of the weapon (screen y grows downwards)
				float down = rnd() * (float) Math.PI;
				p.x = cx + (float) Math.cos(down) * radius * 0.7f;
				p.y = cy + (float) Math.sin(down) * radius * 0.7f;
				p.vx = vx * 0.2f + (rnd() - 0.5f) * 8f * scale;
				p.vy = vy * 0.2f + (5f + rnd() * 15f) * scale;
				p.gravity = 380f * scale;
				// long enough to reach the ground; it splashes there and fades
				p.maxLife = 1.5f;
				p.size = (1.2f + rnd() * 1.0f) * scale;
				// small spread so drops don't all land on one exact line
				p.groundY = groundY + (rnd() - 0.5f) * 4f * scale;
				break;
		}
		p.life = p.maxLife;
		return p;
	}

	/** {@code motionSpeed} slows or speeds up all of the ember's movement; 1 is normal. */
	void update(Particle p, float dt, float time, float motionSpeed)
	{
		float s = p.scale;
		switch (p.design)
		{
			case CINDERS:
			{
				// turbulent updraft
				p.vx += (float) Math.sin(time * 7f + p.seed * 3f) * 70f * s * dt;
				p.vy -= 20f * s * dt;
				float drag = Math.max(0f, 1f - 1.2f * dt);
				p.vx *= drag;
				p.vy *= drag;
				break;
			}
			case WISPS:
			{
				// lazy side-to-side sway while rising
				p.vx += (float) Math.cos(time * p.freq + p.seed) * 90f * s * dt;
				p.vy -= 8f * s * dt;
				float drag = Math.max(0f, 1f - 2f * dt);
				p.vx *= drag;
				p.vy *= drag;
				break;
			}
			case FIREFLIES:
			{
				// wandering heading, eased velocity
				p.rot += (float) Math.sin(time * 1.7f + p.seed * 5f) * 3f * dt;
				float speed = 18f * s;
				float ease = Math.min(1f, 3f * dt);
				p.vx += ((float) Math.cos(p.rot) * speed - p.vx) * ease;
				p.vy += ((float) Math.sin(p.rot) * speed - 6f * s - p.vy) * ease;
				break;
			}
			case DRIPS:
			default:
				p.vy += p.gravity * dt;
				p.vx *= Math.max(0f, 1f - dt);
				break;
		}
		p.x += p.vx * dt * motionSpeed;
		p.y += p.vy * dt * motionSpeed;

		if (p.design == EmberDesign.DRIPS && !p.landed && !Float.isNaN(p.groundY) && p.vy > 0 && p.y >= p.groundY)
		{
			// hit the ground: stop and become a short splash
			p.landed = true;
			p.y = p.groundY;
			p.vx = 0f;
			p.vy = 0f;
			p.gravity = 0f;
			p.maxLife = 0.35f + rnd() * 0.15f;
			p.life = p.maxLife;
		}

		if (p.hist != null)
		{
			p.histTimer += dt;
			if (p.histTimer >= WISP_STEP || p.histCount == 0)
			{
				p.histTimer = 0f;
				System.arraycopy(p.hist, 0, p.hist, 2, p.hist.length - 2);
				p.hist[0] = p.x;
				p.hist[1] = p.y;
				p.histCount = Math.min(WISP_POINTS, p.histCount + 1);
			}
		}
	}

	void draw(Graphics2D g, Particle p, Palette style, float time)
	{
		float f = p.life / p.maxLife;
		// fade in over the first part of their life, so new embers don't pop
		float fadeIn = clamp((1f - f) * 6f, 0f, 1f);
		Stroke old = g.getStroke();
		switch (p.design)
		{
			case CINDERS:
				drawCinder(g, p, style, time, f, fadeIn);
				break;
			case WISPS:
				drawWisp(g, p, style, f * fadeIn);
				break;
			case FIREFLIES:
				drawFirefly(g, p, style, time, f, fadeIn);
				break;
			case DRIPS:
			default:
				if (p.landed)
				{
					drawSplash(g, p, style, 1f - f);
				}
				else
				{
					drawDrip(g, p, style, fadeIn * Math.min(1f, f * 4f));
				}
				break;
		}
		g.setStroke(old);
	}

	private void drawCinder(Graphics2D g, Particle p, Palette style, float time, float f, float fadeIn)
	{
		// white-hot, then the spark colour, then cooling to a dark ember
		float age = 1f - f;
		Color dark = scaleColor(style.getGlow(), 0.55f);
		Color c = age < 0.3f
			? mix(style.getCore(), style.getSpark(), age / 0.3f)
			: mix(style.getSpark(), dark, (age - 0.3f) / 0.7f);
		float flicker = 0.6f + 0.4f * Math.abs((float) (Math.sin(time * 23f + p.seed) * Math.sin(time * 9f + p.seed * 2f)));
		float a = fadeIn * Math.min(1f, f * 1.5f) * flicker;

		// stretched along its motion, like a streak on a long exposure
		line.setLine(p.sx, p.sy, p.tx, p.ty);
		g.setStroke(new BasicStroke(p.ds * 3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(withAlpha(style.getGlow(), 0.12f * a));
		g.draw(line);
		g.setStroke(new BasicStroke(p.ds, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(withAlpha(c, a));
		g.draw(line);
	}

	private void drawWisp(Graphics2D g, Particle p, Palette style, float a)
	{
		// tapered ribbon through the recent positions, thick and bright at the head
		float prevX = p.sx;
		float prevY = p.sy;
		for (int i = 0; i < p.histCount; i++)
		{
			float x = p.histS[i * 2];
			float y = p.histS[i * 2 + 1];
			float k = (float) i / WISP_POINTS;
			line.setLine(prevX, prevY, x, y);
			g.setStroke(new BasicStroke(p.ds * 1.6f * (1f - k) + 0.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(withAlpha(style.getGlow(), 0.45f * a * (1f - k)));
			g.draw(line);
			g.setStroke(new BasicStroke(p.ds * 0.5f * (1f - k) + 0.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(withAlpha(style.getCore(), 0.35f * a * (1f - k)));
			g.draw(line);
			prevX = x;
			prevY = y;
		}
	}

	private void drawFirefly(Graphics2D g, Particle p, Palette style, float time, float f, float fadeIn)
	{
		// mostly dim, with irregular bright blinks
		float blink = (float) Math.sin(time * p.freq + p.seed * 7f);
		float b = clamp((blink - 0.2f) / 0.8f, 0f, 1f);
		b *= b;
		float life = fadeIn * Math.min(1f, f * 3f);
		float a = life * (0.15f + 0.85f * b);

		// a blink swells into a soft glow around a tiny bright point
		float halo = p.ds * (2f + 3f * b);
		ellipse.setFrame(p.sx - halo / 2, p.sy - halo / 2, halo, halo);
		g.setColor(withAlpha(style.getGlow(), 0.22f * a));
		g.fill(ellipse);
		float mid = p.ds * 1.6f;
		ellipse.setFrame(p.sx - mid / 2, p.sy - mid / 2, mid, mid);
		g.setColor(withAlpha(style.getGlow(), 0.45f * a));
		g.fill(ellipse);
		float dot = Math.max(1f, p.ds);
		ellipse.setFrame(p.sx - dot / 2, p.sy - dot / 2, dot, dot);
		g.setColor(withAlpha(style.getCore(), a));
		g.fill(ellipse);
	}

	private void drawDrip(Graphics2D g, Particle p, Palette style, float a)
	{
		// teardrop: heavy round head, thin tail stretched by its fall
		line.setLine(p.sx, p.sy, p.tx, p.ty);
		g.setStroke(new BasicStroke(p.ds * 0.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(withAlpha(style.getGlow(), 0.7f * a));
		g.draw(line);
		float d = p.ds * 1.1f;
		ellipse.setFrame(p.sx - d / 2, p.sy - d / 2, d, d);
		g.setColor(withAlpha(style.getGlow(), a));
		g.fill(ellipse);
		float h = p.ds * 0.35f;
		ellipse.setFrame(p.sx - p.ds * 0.2f - h / 2, p.sy - p.ds * 0.2f - h / 2, h, h);
		g.setColor(withAlpha(style.getCore(), a));
		g.fill(ellipse);
	}

	private void drawSplash(Graphics2D g, Particle p, Palette style, float t)
	{
		// flat puddle that spreads out on the ground, with a thin ring at its edge, then fades
		float fade = 1f - t;
		float w = p.ds * (1.5f + 3f * t);
		float h = w * 0.35f;
		ellipse.setFrame(p.sx - w / 2, p.sy - h / 2, w, h);
		g.setColor(withAlpha(style.getGlow(), 0.5f * fade));
		g.fill(ellipse);
		g.setStroke(new BasicStroke(0.7f));
		g.setColor(withAlpha(style.getCore(), 0.6f * fade));
		g.draw(ellipse);
	}

	/** How far this particle's drawing can reach from its screen position, for the effect layer's bounds. */
	float extent(Particle p)
	{
		float motion = Math.abs(p.tx - p.sx) + Math.abs(p.ty - p.sy);
		float reach = p.ds * 3.5f + 2f + motion;
		if (p.hist != null)
		{
			for (int i = 0; i < p.histCount; i++)
			{
				reach = Math.max(reach, Math.abs(p.histS[i * 2] - p.sx) + Math.abs(p.histS[i * 2 + 1] - p.sy) + p.ds * 2f);
			}
		}
		return reach;
	}

	private float rnd()
	{
		return random.nextFloat();
	}

	/** The colour at {@code alpha}, times the colour's own opacity. */
	static Color withAlpha(Color c, float alpha)
	{
		int a = Math.round(clamp(alpha, 0f, 1f) * c.getAlpha());
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
	}

	private static Color mix(Color from, Color to, float t)
	{
		t = clamp(t, 0f, 1f);
		return new Color(
			Math.round(from.getRed() + (to.getRed() - from.getRed()) * t),
			Math.round(from.getGreen() + (to.getGreen() - from.getGreen()) * t),
			Math.round(from.getBlue() + (to.getBlue() - from.getBlue()) * t),
			Math.round(from.getAlpha() + (to.getAlpha() - from.getAlpha()) * t));
	}

	private static Color scaleColor(Color c, float k)
	{
		return new Color(Math.round(c.getRed() * k), Math.round(c.getGreen() * k), Math.round(c.getBlue() * k), c.getAlpha());
	}

	static float clamp(float v, float lo, float hi)
	{
		return Math.max(lo, Math.min(hi, v));
	}
}
