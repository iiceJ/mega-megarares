package com.megamegarares;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.Arrays;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ColorScheme;

/**
 * A small 3D view of a weapon for picking which faces glow. Glowing faces show in colour, the rest
 * in grey, and what the current tool would change is yellow. Tools: a whole Piece (a separate
 * mesh, like a lamp), a Colour part, a Detail (one colour within one piece, like a lamp's bottle
 * without its cage), or a round Brush. In + mode they make faces glow, in - mode
 * they stop them; click, or press on the weapon and drag. Dragging on empty space (or with the
 * right button) turns the model; scrolling zooms.
 */
final class ModelViewer extends JComponent
{
	enum Tool
	{
		PIECE, COLOUR, DETAIL, BRUSH
	}

	private static final Color HOVER = new Color(255, 220, 80);
	private final Color glowColor;
	// light from the upper left, a bit towards the viewer
	private static final float LX = -0.4f;
	private static final float LY = 0.6f;
	private static final float LZ = 0.7f;
	private static final float LIGHT_LENGTH = (float) Math.sqrt(LX * LX + LY * LY + LZ * LZ);
	private static final long NOTHING_AIMED = Long.MIN_VALUE;

	private final WeaponModel m;
	/** Which faces glow; shared with the window, changed here by the tools. */
	private final boolean[] faceOn;
	private final Runnable onChanged;
	private final Runnable onHover;

	private Tool tool = Tool.PIECE;
	private boolean addMode = true;
	private int brushRadius = 14;

	/** Faces the tool would change at the mouse (or a list row's faces), and how many. */
	private final boolean[] hover;
	private int hoverCount;
	private int mouseX = -1;
	private int mouseY = -1;

	/** The current turn, as a 3x3 rotation (row-major), around the screen's own axes. */
	private final float[] rot = {1, 0, 0, 0, 1, 0, 0, 0, 1};
	private float zoom = 1f;

	// the model turned into its display pose (x right, y up, z towards you), centred
	private final float[] vx;
	private final float[] vy;
	private final float[] vz;
	private final float radius;

	// projected for the last paint
	private final float[] px;
	private final float[] py;
	private final float[] pz;
	private final Integer[] order;
	/** Each face's depth in the current view, its lit colour and its grey (unpicked) colour. */
	private final float[] faceDepth;
	private final Color[] faceColor;
	private final Color[] faceGrey;
	/** Whether the turn or zoom changed since the faces were last projected, and the size they were projected for. */
	private boolean viewChanged = true;
	private int projectedWidth = -1;
	private int projectedHeight = -1;
	private final Polygon poly = new Polygon();

	private int dragX;
	private int dragY;
	/** A press where the tool covers faces paints; one where it covers nothing turns the model. */
	private boolean painting;
	/** Whether the current brush stroke changed any face (saved once, when the stroke ends). */
	private boolean strokeChanged;
	/** What the hover was last worked out for, so an unchanged hover is not worked out again. */
	private long aimed = NOTHING_AIMED;

	ModelViewer(WeaponModel m, boolean[] faceOn, Runnable onChanged, Runnable onHover, Integer viewAngle, Color glow)
	{
		this.m = m;
		// glowing faces show in the weapon's glow colour, bright enough to see on the dark background
		float[] hsb = Color.RGBtoHSB(glow.getRed(), glow.getGreen(), glow.getBlue(), null);
		glowColor = Color.getHSBColor(hsb[0], hsb[1], Math.max(hsb[2], 0.9f));
		this.faceOn = faceOn;
		this.onChanged = onChanged;
		this.onHover = onHover;
		hover = new boolean[m.faceCount];
		setPreferredSize(new Dimension(340, 300));
		setBackground(ColorScheme.DARKER_GRAY_COLOR);
		setOpaque(true);

		vx = new float[m.vertexCount];
		vy = new float[m.vertexCount];
		vz = new float[m.vertexCount];
		radius = orient(viewAngle);
		turn(0.3f, -0.2f);

		px = new float[m.vertexCount];
		py = new float[m.vertexCount];
		pz = new float[m.vertexCount];
		order = new Integer[m.faceCount];
		faceDepth = new float[m.faceCount];
		faceColor = new Color[m.faceCount];
		faceGrey = new Color[m.faceCount];
		for (int i = 0; i < m.faceCount; i++)
		{
			order[i] = i;
			// each face's colour, and the grey it shows as when it doesn't glow: worked out once
			Color base = WeaponTrackerOverlay.hslToColor(m.color[i]);
			faceColor[i] = base;
			int grey = Math.round((base.getRed() * 0.299f + base.getGreen() * 0.587f + base.getBlue() * 0.114f) * 0.25f + 60);
			faceGrey[i] = new Color(grey, grey, grey);
		}

		MouseAdapter mouse = new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				dragX = e.getX();
				dragY = e.getY();
				// paint whenever the tool covers something (exactly what's highlighted); the brush
				// can cover faces even when its centre is just off a thin part, like a blade
				aim(e.getX(), e.getY());
				painting = SwingUtilities.isLeftMouseButton(e) && hoverCount > 0;
				strokeChanged = false;
				if (painting)
				{
					apply();
				}
			}

			@Override
			public void mouseDragged(MouseEvent e)
			{
				if (painting)
				{
					aim(e.getX(), e.getY());
					apply();
					return;
				}
				turn((e.getX() - dragX) * 0.012f, (e.getY() - dragY) * 0.012f);
				dragX = e.getX();
				dragY = e.getY();
				aim(-1, -1);
			}

			@Override
			public void mouseReleased(MouseEvent e)
			{
				painting = false;
				// one change per stroke (or click): saving on every step of a drag is wasted work
				if (strokeChanged)
				{
					strokeChanged = false;
					onChanged.run();
				}
			}

			@Override
			public void mouseMoved(MouseEvent e)
			{
				aim(e.getX(), e.getY());
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				aim(-1, -1);
			}

			@Override
			public void mouseWheelMoved(MouseWheelEvent e)
			{
				zoom = Math.max(0.5f, Math.min(4f, zoom * (float) Math.pow(0.9, e.getPreciseWheelRotation())));
				viewChanged = true;
				repaint();
			}
		};
		addMouseListener(mouse);
		addMouseMotionListener(mouse);
		addMouseWheelListener(mouse);
	}

	void setTool(Tool tool)
	{
		this.tool = tool;
		aimed = NOTHING_AIMED;
		aim(mouseX, mouseY);
	}

	/** The colour parts were grouped again: show the hover with the new parts. */
	void regrouped()
	{
		aimed = NOTHING_AIMED;
		aim(mouseX, mouseY);
	}

	void setAddMode(boolean add)
	{
		addMode = add;
		onHover.run();
	}

	boolean isAddMode()
	{
		return addMode;
	}

	void setBrushRadius(int r)
	{
		brushRadius = r;
		aim(mouseX, mouseY);
	}

	/** How many faces the tool would change right now (0 when the mouse isn't on the weapon). */
	int hoverCount()
	{
		return hoverCount;
	}

	/** Whether all hovered faces already glow. */
	boolean hoverAllOn()
	{
		for (int i = 0; i < hover.length; i++)
		{
			if (hover[i] && !faceOn[i])
			{
				return false;
			}
		}
		return hoverCount > 0;
	}

	/** Shows a list row's faces as hovered (null clears it). */
	void highlight(boolean[] faces)
	{
		aimed = NOTHING_AIMED;
		Arrays.fill(hover, false);
		hoverCount = 0;
		if (faces != null)
		{
			for (int i = 0; i < hover.length; i++)
			{
				if (faces[i])
				{
					hover[i] = true;
					hoverCount++;
				}
			}
		}
		onHover.run();
		repaint();
	}

	/** Works out which faces the tool covers at this point. */
	private void aim(int x, int y)
	{
		mouseX = x;
		mouseY = y;
		// Piece, Colour and Detail: nothing to redo while the mouse stays on the same part
		// (the brush follows the mouse, so it always redraws)
		if (tool != Tool.BRUSH)
		{
			int face = x >= 0 ? faceAt(x, y) : -1;
			long key = face < 0 ? -1L : tool == Tool.PIECE ? m.piece[face]
				: tool == Tool.COLOUR ? (1L << 40) | m.part[face] : (2L << 40) | ((long) m.piece[face] << 20) | m.part[face];
			if (key == aimed)
			{
				return;
			}
			aimed = key;
		}
		Arrays.fill(hover, false);
		hoverCount = 0;
		if (x >= 0)
		{
			if (tool == Tool.BRUSH)
			{
				// the front-most face at points spread over the brush circle
				int step = Math.max(2, brushRadius / 4);
				for (int dy = -brushRadius; dy <= brushRadius; dy += step)
				{
					for (int dx = -brushRadius; dx <= brushRadius; dx += step)
					{
						if (dx * dx + dy * dy <= brushRadius * brushRadius)
						{
							mark(faceAt(x + dx, y + dy));
						}
					}
				}
				mark(faceAt(x, y));
			}
			else
			{
				int face = faceAt(x, y);
				if (face >= 0)
				{
					for (int i = 0; i < m.faceCount; i++)
					{
						boolean samePiece = m.piece[i] == m.piece[face];
						boolean samePart = m.part[i] == m.part[face];
						// Detail: one colour within one piece (a lamp's bottle without its cage)
						if (tool == Tool.PIECE ? samePiece : tool == Tool.COLOUR ? samePart : samePiece && samePart)
						{
							mark(i);
						}
					}
				}
			}
		}
		onHover.run();
		repaint();
	}

	private void mark(int face)
	{
		if (face >= 0 && !hover[face] && m.transparency[face] < 254)
		{
			hover[face] = true;
			hoverCount++;
		}
	}

	/** The tool's faces get the current mode. */
	private void apply()
	{
		boolean changed = false;
		for (int i = 0; i < hover.length; i++)
		{
			if (hover[i] && faceOn[i] != addMode)
			{
				faceOn[i] = addMode;
				changed = true;
			}
		}
		if (changed)
		{
			strokeChanged = true;
			repaint();
		}
	}

	/** Redraw after the glowing faces were changed from outside (list, All / None). */
	void refresh()
	{
		onHover.run();
		repaint();
	}

	/**
	 * Lines the weapon up by its own shape, so every weapon opens the same way: its long direction
	 * points the heavy end at {@code viewAngle} degrees (default: diagonally down-right, the handle
	 * up-left), and its flattest side faces you. With a set angle, the side of the model with more
	 * of it (e.g. a scythe's blade) also goes to the right. Returns the radius of the posed model.
	 */
	private float orient(Integer viewAngle)
	{
		int n = m.vertexCount;
		// centre on the middle of the bounding box; the game's y points down, so flip it
		float minX = Float.MAX_VALUE;
		float minY = Float.MAX_VALUE;
		float minZ = Float.MAX_VALUE;
		float maxX = -Float.MAX_VALUE;
		float maxY = -Float.MAX_VALUE;
		float maxZ = -Float.MAX_VALUE;
		for (int v = 0; v < n; v++)
		{
			minX = Math.min(minX, m.x[v]);
			maxX = Math.max(maxX, m.x[v]);
			minY = Math.min(minY, -m.y[v]);
			maxY = Math.max(maxY, -m.y[v]);
			minZ = Math.min(minZ, m.z[v]);
			maxZ = Math.max(maxZ, m.z[v]);
		}
		float cx = (minX + maxX) / 2;
		float cy = (minY + maxY) / 2;
		float cz = (minZ + maxZ) / 2;
		float[][] p = new float[n][3];
		double[][] cov = new double[3][3];
		for (int v = 0; v < n; v++)
		{
			p[v][0] = m.x[v] - cx;
			p[v][1] = -m.y[v] - cy;
			p[v][2] = m.z[v] - cz;
			for (int i = 0; i < 3; i++)
			{
				for (int j = 0; j < 3; j++)
				{
					cov[i][j] += p[v][i] * p[v][j];
				}
			}
		}

		// the long direction, then the next widest one; the third is the thinnest
		double[] u = mainAxis(cov, new double[]{1, 0.7, 0.3});
		double lambda = dot(u, mul(cov, u));
		double[][] rest = new double[3][3];
		for (int i = 0; i < 3; i++)
		{
			for (int j = 0; j < 3; j++)
			{
				rest[i][j] = cov[i][j] - lambda * u[i] * u[j];
			}
		}
		double[] w0 = Math.abs(u[0]) < 0.9 ? new double[]{1, 0, 0} : new double[]{0, 1, 0};
		double[] v2 = mainAxis(rest, w0);
		double d = dot(v2, u);
		for (int i = 0; i < 3; i++)
		{
			v2[i] -= d * u[i];
		}
		normalize(v2);
		double[] w = {u[1] * v2[2] - u[2] * v2[1], u[2] * v2[0] - u[0] * v2[2], u[0] * v2[1] - u[1] * v2[0]};

		// the heavy end (where most of the model is) points down-right
		double mean = 0;
		for (int v = 0; v < n; v++)
		{
			mean += p[v][0] * u[0] + p[v][1] * u[1] + p[v][2] * u[2];
		}
		if (mean < 0)
		{
			for (int i = 0; i < 3; i++)
			{
				u[i] = -u[i];
				w[i] = -w[i];
			}
		}

		if (viewAngle != null)
		{
			// the side with more of the model goes right (e.g. a scythe's blade curving out)
			double side = 0;
			for (int v = 0; v < n; v++)
			{
				side += p[v][0] * v2[0] + p[v][1] * v2[1] + p[v][2] * v2[2];
			}
			if (side > 0)
			{
				for (int i = 0; i < 3; i++)
				{
					v2[i] = -v2[i];
					w[i] = -w[i];
				}
			}
		}

		// the long axis at the chosen angle (default 35 degrees below horizontal), the second axis
		// at right angles to it
		double a = Math.toRadians(viewAngle != null ? viewAngle : -35);
		float ux = (float) Math.cos(a);
		float uy = (float) Math.sin(a);
		float sx = (float) -Math.sin(a);
		float sy = (float) Math.cos(a);
		float r = 1f;
		for (int v = 0; v < n; v++)
		{
			float tu = (float) (p[v][0] * u[0] + p[v][1] * u[1] + p[v][2] * u[2]);
			float tv = (float) (p[v][0] * v2[0] + p[v][1] * v2[1] + p[v][2] * v2[2]);
			float tw = (float) (p[v][0] * w[0] + p[v][1] * w[1] + p[v][2] * w[2]);
			vx[v] = tu * ux + tv * sx;
			vy[v] = tu * uy + tv * sy;
			vz[v] = tw;
			r = Math.max(r, (float) Math.sqrt(vx[v] * vx[v] + vy[v] * vy[v] + vz[v] * vz[v]));
		}
		return r;
	}

	/** The direction the points spread out most along (power iteration on their covariance). */
	private static double[] mainAxis(double[][] cov, double[] start)
	{
		double[] v = start.clone();
		normalize(v);
		for (int k = 0; k < 40; k++)
		{
			double[] next = mul(cov, v);
			if (normalize(next) == 0)
			{
				return v;
			}
			v = next;
		}
		return v;
	}

	private static double[] mul(double[][] m, double[] v)
	{
		return new double[]{
			m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2],
			m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2],
			m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2]};
	}

	private static double dot(double[] a, double[] b)
	{
		return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
	}

	private static double normalize(double[] v)
	{
		double len = Math.sqrt(dot(v, v));
		if (len > 0)
		{
			v[0] /= len;
			v[1] /= len;
			v[2] /= len;
		}
		return len;
	}

	/**
	 * Turns the weapon around the screen's vertical axis by {@code across} (dragging sideways) and
	 * around its horizontal axis by {@code down} (dragging up or down), as seen right now.
	 */
	private void turn(float across, float down)
	{
		float c = (float) Math.cos(across);
		float s = (float) Math.sin(across);
		applyLeft(new float[]{c, 0, s, 0, 1, 0, -s, 0, c});
		c = (float) Math.cos(down);
		s = (float) Math.sin(down);
		applyLeft(new float[]{1, 0, 0, 0, c, -s, 0, s, c});
		orthonormalize();
		viewChanged = true;
		repaint();
	}

	/** rot = r * rot */
	private void applyLeft(float[] r)
	{
		float[] out = new float[9];
		for (int i = 0; i < 3; i++)
		{
			for (int j = 0; j < 3; j++)
			{
				out[i * 3 + j] = r[i * 3] * rot[j] + r[i * 3 + 1] * rot[3 + j] + r[i * 3 + 2] * rot[6 + j];
			}
		}
		System.arraycopy(out, 0, rot, 0, 9);
	}

	/** Keeps the rotation clean after many small turns (no slow stretching from rounding). */
	private void orthonormalize()
	{
		float[] a = {rot[0], rot[1], rot[2]};
		float[] b = {rot[3], rot[4], rot[5]};
		float la = (float) Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
		for (int i = 0; i < 3; i++)
		{
			a[i] /= la;
		}
		float d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
		for (int i = 0; i < 3; i++)
		{
			b[i] -= d * a[i];
		}
		float lb = (float) Math.sqrt(b[0] * b[0] + b[1] * b[1] + b[2] * b[2]);
		for (int i = 0; i < 3; i++)
		{
			b[i] /= lb;
		}
		rot[0] = a[0];
		rot[1] = a[1];
		rot[2] = a[2];
		rot[3] = b[0];
		rot[4] = b[1];
		rot[5] = b[2];
		rot[6] = a[1] * b[2] - a[2] * b[1];
		rot[7] = a[2] * b[0] - a[0] * b[2];
		rot[8] = a[0] * b[1] - a[1] * b[0];
	}

	/** Turns and projects every corner for the current view, and sorts faces far to near. */
	private void project()
	{
		if (!viewChanged && getWidth() == projectedWidth && getHeight() == projectedHeight)
		{
			return;
		}
		viewChanged = false;
		projectedWidth = getWidth();
		projectedHeight = getHeight();
		float scale = Math.min(getWidth(), getHeight()) * 0.42f / radius * zoom;
		for (int v = 0; v < m.vertexCount; v++)
		{
			float x = vx[v];
			float y = vy[v];
			float z = vz[v];
			px[v] = getWidth() / 2f + (rot[0] * x + rot[1] * y + rot[2] * z) * scale;
			py[v] = getHeight() / 2f - (rot[3] * x + rot[4] * y + rot[5] * z) * scale;
			pz[v] = rot[6] * x + rot[7] * y + rot[8] * z;
		}
		for (int i = 0; i < m.faceCount; i++)
		{
			faceDepth[i] = pz[m.a[i]] + pz[m.b[i]] + pz[m.c[i]];
		}
		Arrays.sort(order, (x, y) -> Float.compare(faceDepth[x], faceDepth[y]));
	}

	@Override
	protected void paintComponent(Graphics graphics)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		g.setColor(getBackground());
		g.fillRect(0, 0, getWidth(), getHeight());
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		project();

		for (Integer i : order)
		{
			if (m.transparency[i] >= 254)
			{
				continue;
			}
			int a = m.a[i];
			int b = m.b[i];
			int c = m.c[i];
			// flat shading from the face's facing (both sides lit)
			float ux = px[b] - px[a];
			float uy = py[a] - py[b];
			float uz = pz[b] - pz[a];
			float wx = px[c] - px[a];
			float wy = py[a] - py[c];
			float wz = pz[c] - pz[a];
			float nx = uy * wz - uz * wy;
			float ny = uz * wx - ux * wz;
			float nz = ux * wy - uy * wx;
			float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
			float light = nl == 0 ? 0.7f : 0.45f + 0.55f * Math.abs((nx * LX + ny * LY + nz * LZ) / (nl * LIGHT_LENGTH));

			Color base = faceColor[i];
			if (hover[i])
			{
				base = mix(base, HOVER, 0.65f);
			}
			else if (faceOn[i])
			{
				// glows: in the glow colour, like in game, with light shading to keep the shape readable
				base = glowColor;
				light = 0.6f + 0.4f * light;
			}
			else
			{
				// doesn't glow: plain grey, visible on the dark background but clearly off
				base = faceGrey[i];
			}
			Color shaded = new Color(
				Math.min(255, Math.round(base.getRed() * light)),
				Math.min(255, Math.round(base.getGreen() * light)),
				Math.min(255, Math.round(base.getBlue() * light)), 255 - m.transparency[i]);

			poly.reset();
			poly.addPoint(Math.round(px[a]), Math.round(py[a]));
			poly.addPoint(Math.round(px[b]), Math.round(py[b]));
			poly.addPoint(Math.round(px[c]), Math.round(py[c]));
			g.setColor(shaded);
			g.fill(poly);
			// the edge in the same colour too, so there are no hairline gaps between faces
			g.draw(poly);
		}

		if (tool == Tool.BRUSH && mouseX >= 0)
		{
			g.setColor(new Color(255, 255, 255, 140));
			g.setStroke(new BasicStroke(1f));
			g.drawOval(mouseX - brushRadius, mouseY - brushRadius, brushRadius * 2, brushRadius * 2);
		}
		g.dispose();
	}

	/** The nearest face under this point, or -1. */
	private int faceAt(int x, int y)
	{
		for (int k = order.length - 1; k >= 0; k--)
		{
			int i = order[k];
			if (m.transparency[i] >= 254)
			{
				continue;
			}
			if (inside(x, y, m.a[i], m.b[i], m.c[i]))
			{
				return i;
			}
		}
		return -1;
	}

	private boolean inside(float x, float y, int a, int b, int c)
	{
		float area = (px[b] - px[a]) * (py[c] - py[a]) - (py[b] - py[a]) * (px[c] - px[a]);
		if (area == 0)
		{
			return false;
		}
		float d1 = (x - px[b]) * (py[a] - py[b]) - (px[a] - px[b]) * (y - py[b]);
		float d2 = (x - px[c]) * (py[b] - py[c]) - (px[b] - px[c]) * (y - py[c]);
		float d3 = (x - px[a]) * (py[c] - py[a]) - (px[c] - px[a]) * (y - py[a]);
		boolean neg = d1 < 0 || d2 < 0 || d3 < 0;
		boolean pos = d1 > 0 || d2 > 0 || d3 > 0;
		return !(neg && pos);
	}

	private static Color mix(Color from, Color to, float t)
	{
		return new Color(
			Math.round(from.getRed() + (to.getRed() - from.getRed()) * t),
			Math.round(from.getGreen() + (to.getGreen() - from.getGreen()) * t),
			Math.round(from.getBlue() + (to.getBlue() - from.getBlue()) * t));
	}
}
