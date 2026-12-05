package com.megamegarares;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.function.Consumer;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;

/** Small icons for the side panel, drawn in code so the plugin needs no image files. */
final class PanelIcons
{
	private static final int SIZE = 14;
	private static final Color NORMAL = ColorScheme.LIGHT_GRAY_COLOR;
	private static final Color HOVER = Color.WHITE;

	private PanelIcons()
	{
	}

	static ImageIcon chevronRight(Color c)
	{
		return draw(c, g ->
		{
			Path2D.Float p = new Path2D.Float();
			p.moveTo(5, 3);
			p.lineTo(9, 7);
			p.lineTo(5, 11);
			g.draw(p);
		});
	}

	static ImageIcon chevronDown(Color c)
	{
		return draw(c, g ->
		{
			Path2D.Float p = new Path2D.Float();
			p.moveTo(3, 5);
			p.lineTo(7, 9);
			p.lineTo(11, 5);
			g.draw(p);
		});
	}

	/** Circular arrow: "put back" / "use the main colour again". */
	static ImageIcon revert(Color c)
	{
		return draw(c, g ->
		{
			g.draw(new Arc2D.Float(2, 2, 10, 10, 60, 270, Arc2D.OPEN));
			Path2D.Float head = new Path2D.Float();
			head.moveTo(10, 1);
			head.lineTo(10.5f, 4.5f);
			head.lineTo(7, 4);
			g.draw(head);
		});
	}

	/** A flat icon-only button that lightens on hover. */
	static JButton button(java.util.function.Function<Color, ImageIcon> icon, String tooltip)
	{
		JButton b = new JButton(icon.apply(NORMAL));
		b.setRolloverIcon(icon.apply(HOVER));
		b.setToolTipText(tooltip);
		b.setBorder(new EmptyBorder(2, 2, 2, 2));
		b.setContentAreaFilled(false);
		b.setBorderPainted(false);
		b.setFocusPainted(false);
		b.setFocusable(false);
		b.setOpaque(false);
		return b;
	}

	private static ImageIcon draw(Color c, Consumer<Graphics2D> paint)
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.setColor(c);
		g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		paint.accept(g);
		g.dispose();
		return new ImageIcon(img);
	}
}
