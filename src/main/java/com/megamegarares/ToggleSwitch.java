package com.megamegarares;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import javax.swing.JComponent;
import net.runelite.client.ui.ColorScheme;

/** A small on/off switch in RuneLite's colours. */
final class ToggleSwitch extends JComponent
{
	private static final int W = 26;
	private static final int H = 14;

	private boolean on;

	ToggleSwitch(boolean on, String tooltip, Consumer<Boolean> onChange)
	{
		this.on = on;
		setToolTipText(tooltip);
		setPreferredSize(new Dimension(W, H));
		setMinimumSize(new Dimension(W, H));
		setMaximumSize(new Dimension(W, H));
		setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		addMouseListener(new MouseAdapter()
		{
			// on press, so a tiny mouse movement during the click doesn't lose it
			@Override
			public void mousePressed(MouseEvent e)
			{
				ToggleSwitch.this.on = !ToggleSwitch.this.on;
				repaint();
				onChange.accept(ToggleSwitch.this.on);
			}
		});
	}

	@Override
	protected void paintComponent(Graphics graphics)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		int y = (getHeight() - H) / 2;
		g.setColor(on ? ColorScheme.BRAND_ORANGE : ColorScheme.MEDIUM_GRAY_COLOR);
		g.fillRoundRect(0, y, W, H, H, H);
		g.setColor(on ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
		int knob = H - 4;
		g.fillOval(on ? W - knob - 2 : 2, y + 2, knob, knob);
		g.dispose();
	}
}
