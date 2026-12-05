package com.megamegarares;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JToggleButton;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.colorpicker.ColorPickerManager;
import net.runelite.client.ui.components.colorpicker.RuneliteColorPicker;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.ColorUtil;

/**
 * The Mega Megarares side panel: a tile per megarare (its own item picture), then the chosen
 * one's name, switch and colour, then one line per effect. An effect's settings show only while
 * it's on. Every change is saved straight away and shows in game on the next frame.
 */
@Slf4j
class MegaMegararesPanel extends PluginPanel
{
	private static final int CONTROL_W = 92;
	private static final int ROW_H = 24;
	private static final Color DIVIDER = ColorScheme.MEDIUM_GRAY_COLOR;
	private static final int CHIP = 22;

	private final SetupStore store;
	private final ColorPickerManager colorPickerManager;
	private final Client client;
	private final ClientThread clientThread;
	private final PickState pick;
	private final WeaponTrackerOverlay overlay;
	private final ItemManager itemManager;

	private final JPanel content = new JPanel();
	private final JLabel status = new JLabel();
	/** The megarare (and Scythe kit) the panel shows; null until there is one. */
	private WeaponSetup expanded;
	/** The megarare you're holding, or null. */
	private WeaponSetup held;
	/** Whether the Glowing parts line is open. */
	private boolean partsOpen;
	/** For weapons with versions: which version the panel is showing. */
	private final Map<String, WeaponSetup> chosenVersion = new HashMap<>();
	private PickWindow pickWindow;
	// what the open 3D window shows, so changing the grouping steps can rebuild it
	private WeaponSetup pickSetup;
	/** Spinner changes show straight away but are saved once they stop for a moment. */
	private final Timer saveTimer;

	@Inject
	MegaMegararesPanel(SetupStore store, ColorPickerManager colorPickerManager, Client client, ClientThread clientThread,
		PickState pick, WeaponTrackerOverlay overlay, ItemManager itemManager)
	{
		this.overlay = overlay;
		this.store = store;
		this.colorPickerManager = colorPickerManager;
		this.client = client;
		this.clientThread = clientThread;
		this.pick = pick;
		this.itemManager = itemManager;
		saveTimer = new Timer(400, e -> store.save());
		saveTimer.setRepeats(false);
		// a click in game changed the glowing parts: show the new lists
		pick.onChange = this::rebuild;

		setLayout(new BorderLayout());
		setBorder(new EmptyBorder(6, 6, 6, 6));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		status.setFont(FontManager.getRunescapeSmallFont());
		status.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		status.setBorder(new EmptyBorder(6, 2, 0, 2));
		status.setAlignmentX(LEFT_ALIGNMENT);
		status.setVisible(false);
		add(content, BorderLayout.NORTH);
	}

	/** The plugin is turned off: saves a pending change and closes the 3D picking window, if open. */
	void close()
	{
		if (saveTimer.isRunning())
		{
			saveTimer.stop();
			store.save();
		}
		closePickWindow();
	}

	/** Closes the 3D picking window, if open. */
	void closePickWindow()
	{
		if (pickWindow != null)
		{
			pickWindow.dispose();
			pickWindow = null;
		}
	}

	void rebuild()
	{
		content.removeAll();
		List<WeaponSetup> rows = new ArrayList<>();
		for (WeaponSetup setup : store.all())
		{
			// a weapon with versions (the Scythe's ornament kits) is one tile
			if (store.isRow(setup))
			{
				rows.add(setup);
			}
		}
		if (!rows.isEmpty())
		{
			WeaponSetup row = rowOf(expanded, rows);
			if (row == null)
			{
				row = rows.get(0);
				expanded = shownVersion(row);
			}
			WeaponSetup s = shownVersion(row);
			content.add(tiles(rows, row));
			content.add(Box.createVerticalStrut(10));
			content.add(header(row, s));
			content.add(Box.createVerticalStrut(8));
			content.add(effects(s));
			content.add(Box.createVerticalStrut(14));
			content.add(resetButton());
		}
		content.add(status);
		content.revalidate();
		content.repaint();
	}

	/** The tile (one per megarare) that shows this setup, or null. */
	private WeaponSetup rowOf(WeaponSetup s, List<WeaponSetup> rows)
	{
		if (s == null)
		{
			return null;
		}
		for (WeaponSetup row : rows)
		{
			if (store.versions(row).contains(s))
			{
				return row;
			}
		}
		return null;
	}

	private void showStatus(String text)
	{
		status.setText(text);
		status.setVisible(true);
	}

	// ---- a tile per megarare

	/** The tiles in a grid; click one to show it, or drag it onto another place to reorder them. */
	private JPanel tiles(List<WeaponSetup> rows, WeaponSetup chosen)
	{
		JPanel grid = new JPanel(new GridLayout(0, 2, 5, 5));
		grid.setOpaque(false);
		grid.setAlignmentX(LEFT_ALIGNMENT);
		List<JPanel> tiles = new ArrayList<>();
		for (WeaponSetup row : rows)
		{
			JPanel tile = tile(row, row == chosen);
			tiles.add(tile);
			grid.add(tile);
		}
		for (int i = 0; i < tiles.size(); i++)
		{
			int from = i;
			WeaponSetup row = rows.get(i);
			JPanel tile = tiles.get(i);
			MouseAdapter mouse = new MouseAdapter()
			{
				private int pressX;
				private int pressY;
				private boolean dragging;
				/** Where it would land: a tile's place, or -1. */
				private int target = -1;

				@Override
				public void mousePressed(MouseEvent e)
				{
					pressX = e.getX();
					pressY = e.getY();
					dragging = false;
				}

				@Override
				public void mouseDragged(MouseEvent e)
				{
					if (!SwingUtilities.isLeftMouseButton(e))
					{
						return;
					}
					if (!dragging && Math.abs(e.getX() - pressX) + Math.abs(e.getY() - pressY) > 6)
					{
						dragging = true;
						grid.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
					}
					if (dragging)
					{
						Component over = grid.getComponentAt(SwingUtilities.convertPoint(tile, e.getPoint(), grid));
						showTarget(tiles, from, target = tiles.indexOf(over));
					}
				}

				@Override
				public void mouseReleased(MouseEvent e)
				{
					if (!SwingUtilities.isLeftMouseButton(e))
					{
						return;
					}
					if (!dragging)
					{
						if (row != chosen)
						{
							expanded = shownVersion(row);
							rebuild();
						}
						return;
					}
					dragging = false;
					grid.setCursor(Cursor.getDefaultCursor());
					int to = target;
					target = -1;
					if (to < 0 || to == from)
					{
						showTarget(tiles, from, -1);
						return;
					}
					clientThread.invoke(() ->
					{
						// on the game's thread, so the effects never see a half-moved list; moveRow
						// counts places before the move, so landing after its own place is one more
						store.moveRow(row, to > from ? to + 1 : to);
						SwingUtilities.invokeLater(() -> rebuild());
					});
				}
			};
			tile.addMouseListener(mouse);
			tile.addMouseMotionListener(mouse);
		}
		return grid;
	}

	/** While dragging: the dragged tile dims, the place it would land gets an orange edge. */
	private static void showTarget(List<JPanel> tiles, int from, int target)
	{
		for (int i = 0; i < tiles.size(); i++)
		{
			JPanel t = tiles.get(i);
			if (i == target && target != from)
			{
				t.setBorder(BorderFactory.createLineBorder(ColorScheme.BRAND_ORANGE));
			}
			else
			{
				t.setBorder((Border) t.getClientProperty("border"));
			}
		}
	}

	/** Its picture and name, faded while it's off, over a stripe in its colour. */
	private JPanel tile(WeaponSetup row, boolean chosen)
	{
		WeaponSetup shown = shownVersion(row);
		boolean on = store.isOn(row);

		JPanel tile = new JPanel(new BorderLayout());
		tile.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		Border border = BorderFactory.createLineBorder(chosen ? ColorScheme.LIGHT_GRAY_COLOR : ColorScheme.DARKER_GRAY_COLOR);
		tile.setBorder(border);
		// to put back after showing where a dragged tile would land
		tile.putClientProperty("border", border);
		tile.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		boolean holding = held != null && store.versions(row).contains(held);
		tile.setToolTipText(holding ? row.name + " (holding)" : row.name);

		JLabel picture = new JLabel(itemIcon(shown.itemIds.get(0), on), SwingConstants.CENTER);
		picture.setBorder(new EmptyBorder(6, 0, 2, 0));
		tile.add(picture, BorderLayout.NORTH);

		JLabel name = new JLabel(row.name, SwingConstants.CENTER);
		name.setFont(FontManager.getRunescapeSmallFont());
		name.setForeground(chosen ? Color.WHITE : on ? ColorScheme.LIGHT_GRAY_COLOR : Color.GRAY);
		name.setBorder(new EmptyBorder(0, 2, 5, 2));
		tile.add(name, BorderLayout.CENTER);

		JPanel stripe = new JPanel();
		stripe.setBackground(on ? accent(shown) : ColorScheme.MEDIUM_GRAY_COLOR);
		stripe.setPreferredSize(new Dimension(0, 3));
		tile.add(stripe, BorderLayout.SOUTH);

		tile.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseEntered(MouseEvent e)
			{
				tile.setBackground(ColorScheme.DARKER_GRAY_HOVER_COLOR);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				tile.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			}
		});
		return tile;
	}

	/** The game's own picture of the item (it fills in once the game has drawn it), faded when off. */
	private Icon itemIcon(int itemId, boolean on)
	{
		AsyncBufferedImage image = itemManager.getImage(itemId);
		ImageIcon icon = new ImageIcon(image);
		image.onLoaded(() -> SwingUtilities.invokeLater(this::repaint));
		if (on)
		{
			return icon;
		}
		return new Icon()
		{
			@Override
			public void paintIcon(Component c, Graphics g, int x, int y)
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.35f));
				icon.paintIcon(c, g2, x, y);
				g2.dispose();
			}

			@Override
			public int getIconWidth()
			{
				return icon.getIconWidth();
			}

			@Override
			public int getIconHeight()
			{
				return icon.getIconHeight();
			}
		};
	}

	/** The weapon's colour for lines and stripes: its glow, or a lighter shade if that's too dark to see. */
	private static Color accent(WeaponSetup s)
	{
		Palette p = s.palette();
		Color c = p.getGlow();
		double luma = 0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue();
		Color picked = luma < 70 ? p.getSpark() : c;
		return new Color(picked.getRed(), picked.getGreen(), picked.getBlue());
	}

	// ---- the chosen megarare: name, switch, kit and colour

	private JPanel header(WeaponSetup row, WeaponSetup s)
	{
		JPanel box = column();

		JPanel top = new JPanel(new BorderLayout(6, 0));
		top.setOpaque(false);
		top.setAlignmentX(LEFT_ALIGNMENT);
		top.setMaximumSize(new Dimension(Integer.MAX_VALUE, ROW_H + 2));
		JLabel name = new JLabel(row.name);
		name.setFont(FontManager.getRunescapeBoldFont());
		boolean on = store.isOn(row);
		name.setForeground(on ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
		top.add(name, BorderLayout.CENTER);
		top.add(wrapRight(new ToggleSwitch(on, null, v ->
		{
			store.setOn(row, v);
			rebuild();
		})), BorderLayout.EAST);
		box.add(top);

		boolean holding = held != null && store.versions(row).contains(held);
		if (holding || s.versionGroup != null)
		{
			JPanel line = new JPanel(new BorderLayout(6, 0));
			line.setOpaque(false);
			line.setAlignmentX(LEFT_ALIGNMENT);
			line.setMaximumSize(new Dimension(Integer.MAX_VALUE, ROW_H + 2));
			if (holding)
			{
				JLabel holdingLabel = new JLabel("Holding");
				holdingLabel.setFont(FontManager.getRunescapeSmallFont());
				holdingLabel.setForeground(ColorScheme.BRAND_ORANGE);
				line.add(holdingLabel, BorderLayout.CENTER);
			}
			if (s.versionGroup != null)
			{
				line.add(wrapRight(kitBox(s)), BorderLayout.EAST);
			}
			box.add(line);
		}

		box.add(Box.createVerticalStrut(8));
		box.add(themes(s));
		return box;
	}

	/** The Scythe's ornament kits: each version has its own look. */
	private JComboBox<String> kitBox(WeaponSetup s)
	{
		List<WeaponSetup> versions = store.versions(s);
		String[] names = new String[versions.size()];
		for (int i = 0; i < names.length; i++)
		{
			names[i] = versions.get(i).versionName;
		}
		JComboBox<String> box = combo(names, s.versionName, v ->
		{
			for (WeaponSetup other : versions)
			{
				if (other.versionName.equals(v))
				{
					chosenVersion.put(s.versionGroup, other);
					expanded = other;
				}
			}
			SwingUtilities.invokeLater(this::rebuild);
		});
		box.setPreferredSize(new Dimension(CONTROL_W, ROW_H - 2));
		return box;
	}

	/** A circle per theme with its name under it; Custom opens the colour picker. */
	private JPanel themes(WeaponSetup s)
	{
		ParticleStyle[] all = ParticleStyle.values();
		JPanel strip = new JPanel(new GridLayout(1, all.length, 0, 0));
		strip.setOpaque(false);
		strip.setAlignmentX(LEFT_ALIGNMENT);
		for (ParticleStyle style : all)
		{
			boolean chosen = s.color == style;
			Color fill = style != ParticleStyle.CUSTOM ? style.getPalette().getGlow()
				: chosen ? WeaponSetup.argb(s.customColor) : null;
			JPanel chip = new JPanel(new BorderLayout(0, 2));
			chip.setOpaque(false);
			chip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			chip.add(circle(fill, chosen), BorderLayout.CENTER);
			JLabel label = new JLabel(style.toString(), SwingConstants.CENTER);
			label.setFont(FontManager.getRunescapeSmallFont());
			label.setForeground(chosen ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
			chip.add(label, BorderLayout.SOUTH);
			chip.addMouseListener(new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					if (!SwingUtilities.isLeftMouseButton(e))
					{
						return;
					}
					if (style == ParticleStyle.CUSTOM)
					{
						pickCustom(s, chip);
					}
					else if (!chosen)
					{
						useTheme(s, style);
					}
				}
			});
			strip.add(chip);
		}
		return strip;
	}

	/** A theme: every colour comes from it again. */
	private void useTheme(WeaponSetup s, ParticleStyle style)
	{
		s.color = style;
		s.customColor = style.getPalette().getGlow().getRGB();
		s.innerGlowColor = null;
		s.haloColor = null;
		s.trailColor = null;
		s.sparkColor = null;
		saveAndRebuild();
	}

	/** RuneLite's colour picker for your own colour, starting from the one in use. */
	private void pickCustom(WeaponSetup s, JComponent near)
	{
		Color start = WeaponSetup.argb(s.customColor);
		RuneliteColorPicker picker = colorPickerManager.create(this, start, "Custom colour", false);
		picker.setLocationRelativeTo(near);
		picker.setOnClose(c ->
		{
			if (s.color != ParticleStyle.CUSTOM || !c.equals(start))
			{
				s.customColor = c.getRGB();
				s.color = ParticleStyle.CUSTOM;
				saveAndRebuild();
			}
		});
		picker.setVisible(true);
	}

	/** A colour circle; the chosen one has a white ring, an unset one is a dashed outline. */
	private static JComponent circle(Color fill, boolean chosen)
	{
		JComponent c = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics graphics)
			{
				Graphics2D g = (Graphics2D) graphics.create();
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				int x = (getWidth() - CHIP) / 2;
				int y = (getHeight() - CHIP) / 2;
				if (fill != null)
				{
					g.setColor(new Color(fill.getRed(), fill.getGreen(), fill.getBlue()));
					g.fillOval(x, y, CHIP, CHIP);
					g.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
					g.drawOval(x, y, CHIP - 1, CHIP - 1);
				}
				else
				{
					g.setColor(ColorScheme.LIGHT_GRAY_COLOR);
					g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{3f, 3f}, 0f));
					g.drawOval(x, y, CHIP - 1, CHIP - 1);
				}
				if (chosen)
				{
					g.setColor(Color.WHITE);
					g.setStroke(new BasicStroke(2f));
					g.drawOval(x - 3, y - 3, CHIP + 5, CHIP + 5);
				}
				g.dispose();
			}
		};
		c.setPreferredSize(new Dimension(CHIP + 8, CHIP + 8));
		return c;
	}

	/** The version of this weapon the panel shows (the one picked in the Kit dropdown). */
	private WeaponSetup shownVersion(WeaponSetup row)
	{
		if (row.versionGroup == null)
		{
			return row;
		}
		WeaponSetup chosen = chosenVersion.get(row.versionGroup);
		return chosen != null && store.versions(row).contains(chosen) ? chosen : row;
	}

	private JComponent resetButton()
	{
		JButton reset = new JButton("Reset all to default");
		reset.setFocusable(false);
		reset.addActionListener(e -> confirmReset());
		return fullWidth(reset);
	}

	private void confirmReset()
	{
		int answer = JOptionPane.showConfirmDialog(this,
			"Reset all megarares to default?\nYour changes will be lost.",
			"Reset", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
		if (answer != JOptionPane.OK_OPTION)
		{
			return;
		}
		pick.stop();
		closePickWindow();
		clientThread.invoke(() ->
		{
			store.resetBuiltIns();
			SwingUtilities.invokeLater(() ->
			{
				// keep the same weapon open and the same kit chosen, now with its fresh setup
				WeaponSetup open = store.sameBuiltIn(expanded);
				if (open != null)
				{
					expanded = open;
				}
				chosenVersion.replaceAll((group, kit) ->
				{
					WeaponSetup fresh = store.sameBuiltIn(kit);
					return fresh != null ? fresh : kit;
				});
				showStatus("Reset to default.");
				rebuild();
			});
		});
	}

	private int equippedWeaponId()
	{
		return WeaponTrackerOverlay.equippedWeaponId(client.getLocalPlayer());
	}

	/** The megarare (and Scythe kit) you're holding now, or null: its tile opens and is marked. */
	void setHeld(WeaponSetup s)
	{
		held = s;
		if (s != null)
		{
			expanded = s;
			if (s.versionGroup != null)
			{
				chosenVersion.put(s.versionGroup, s);
			}
		}
		rebuild();
	}

	// ---- one line per effect; its settings show while it's on

	private JPanel effects(WeaponSetup s)
	{
		JPanel body = column();
		Color accent = accent(s);

		JPanel particles = effect(body, "Particles", s.embers, null, v -> s.embers = v, accent);
		if (particles != null)
		{
			particles.add(row("Style", combo(EmberDesign.values(), s.emberStyle, v -> save(() -> s.emberStyle = v))));
			particles.add(row("Size %", percent(s.emberSize, 25, 300, v -> s.emberSize = v)));
			particles.add(row("Speed %", percent(s.emberSpeed, 0, 500, v -> s.emberSpeed = v)));
			particles.add(row("Lifespan %", percent(s.emberLifespan, 10, 250, v -> s.emberLifespan = v)));
			particles.add(row("Amount %", percent(s.emberAmount, 10, 500, v -> s.emberAmount = v)));
		}

		JPanel sparks = effect(body, "Sparks", s.sparks, "Sparks fly on swings", v -> s.sparks = v, accent);
		if (sparks != null)
		{
			if (s.shots() == null)
			{
				sparks.add(row("Amount %", percent(s.sparkAmount, 10, 500, v -> s.sparkAmount = v)));
				sparks.add(row("Size %", percent(s.sparkSize, 25, 300, v -> s.sparkSize = v)));
				sparks.add(row("Colour", partSwatch("Spark colour", s.sparkColor, s, v -> s.sparkColor = v)));
				sparks.add(row("Max hits only", new ToggleSwitch(s.maxHitsOnly, null, v -> save(() -> s.maxHitsOnly = v)), false));
			}
			else
			{
				// a bow or staff: the weapon sparks as it fires, the target as the shot lands (long
				// after), or both; each place has its own amount and size
				sparks.add(row("Sparks at", combo(SparksAt.values(), SparksAt.of(s), v ->
				{
					s.shotSparks = v.weapon;
					s.targetSparks = v.target;
					saveAndRebuild();
				})));
				sparks.add(row("Colour", partSwatch("Spark colour", s.sparkColor, s, v -> s.sparkColor = v)));
				if (s.shotSparks)
				{
					sparks.add(row("Weapon amount %", percent(s.shotSparkAmount, 10, 500, v -> s.shotSparkAmount = v)));
					sparks.add(row("Weapon size %", percent(s.shotSparkSize, 10, 300, v -> s.shotSparkSize = v)));
				}
				if (s.targetSparks)
				{
					sparks.add(row("Target amount %", percent(s.sparkAmount, 10, 500, v -> s.sparkAmount = v)));
					sparks.add(row("Target size %", percent(s.sparkSize, 25, 300, v -> s.sparkSize = v)));
					// a shot's max hit isn't known when it leaves the weapon: only the target's bursts
					sparks.add(row("Max hits only", new ToggleSwitch(s.maxHitsOnly, null, v -> save(() -> s.maxHitsOnly = v)), false));
				}
			}
		}

		JPanel inner = effect(body, "Inner glow", s.innerGlow, null, v -> s.innerGlow = v, accent);
		if (inner != null)
		{
			inner.add(row("Strength %", percent(s.innerGlowStrength, 10, 300, v -> s.innerGlowStrength = v)));
			inner.add(row("Colour", partSwatch("Inner glow colour", s.innerGlowColor, s, v -> s.innerGlowColor = v)));
		}

		JPanel halo = effect(body, "Halo", s.halo, null, v -> s.halo = v, accent);
		if (halo != null)
		{
			halo.add(row("Size %", percent(s.haloSize, 25, 300, v -> s.haloSize = v)));
			halo.add(row("Colour", partSwatch("Halo colour", s.haloColor, s, v -> s.haloColor = v)));
			halo.add(row("Strength %", percent(s.glowStrength, 10, 300, v -> s.glowStrength = v)));
		}

		JPanel trail = effect(body, "Trail", s.trail, null, v -> s.trail = v, accent);
		if (trail != null)
		{
			trail.add(row("Style", combo(TrailStyle.values(), s.trailStyle, v -> save(() -> s.trailStyle = v))));
			trail.add(row("Colour", partSwatch("Trail colour", s.trailColor, s, v -> s.trailColor = v)));
			trail.add(row("Length (ms)", number(s.trailLength, 50, 1500, 25, v -> s.trailLength = v)));
			trail.add(row("Strength %", percent(s.trailStrength, 10, 300, v -> s.trailStrength = v)));
			if (s.shots() != null)
			{
				// the Twisted bow's arrows, the Shadow's spells
				trail.add(row("On " + s.shots(), new ToggleSwitch(s.shotTrail, null, v -> save(() -> s.shotTrail = v)), false));
			}
			trail.add(row("When moving", new ToggleSwitch(s.trailWhileMoving,
				"Leave a trail when you walk or run",
				v -> save(() -> s.trailWhileMoving = v)), false));
		}

		// which parts glow: opened by clicking its line, and always open while picking in game
		boolean open = partsOpen || pick.isPicking(s);
		JPanel parts = line("Glowing parts", open ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR,
			new JLabel(open ? PanelIcons.chevronDown(ColorScheme.LIGHT_GRAY_COLOR) : PanelIcons.chevronRight(ColorScheme.LIGHT_GRAY_COLOR)));
		parts.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		parts.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				if (SwingUtilities.isLeftMouseButton(e))
				{
					partsOpen = !open;
					rebuild();
				}
			}
		});
		body.add(parts);
		if (open)
		{
			body.add(settings(glowingPartCard(s), accent));
		}
		return body;
	}

	/**
	 * An effect's line: its name and switch. While it's on, returns the column for its settings
	 * (already added under the line); while off, null.
	 */
	private JPanel effect(JPanel body, String title, boolean on, String tip, Consumer<Boolean> set, Color accent)
	{
		body.add(line(title, on ? Color.WHITE : Color.GRAY, new ToggleSwitch(on, tip, v ->
		{
			set.accept(v);
			saveAndRebuild();
		})));
		if (!on)
		{
			return null;
		}
		JPanel settings = column();
		body.add(settings(settings, accent));
		return settings;
	}

	/** A line with a divider above it: a name on the left, a control on the right. */
	private static JPanel line(String title, Color color, JComponent right)
	{
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		line.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(1, 0, 0, 0, DIVIDER), new EmptyBorder(6, 2, 6, 2)));
		line.setMaximumSize(new Dimension(Integer.MAX_VALUE, ROW_H + 13));
		JLabel label = new JLabel(title);
		label.setFont(FontManager.getRunescapeBoldFont());
		label.setForeground(color);
		line.add(label, BorderLayout.CENTER);
		line.add(wrapRight(right), BorderLayout.EAST);
		return line;
	}

	/** Settings under an effect's line, set in with a thin line in the weapon's colour. */
	private static JPanel settings(JPanel column, Color accent)
	{
		JPanel holder = new JPanel(new BorderLayout());
		holder.setOpaque(false);
		holder.setAlignmentX(LEFT_ALIGNMENT);
		holder.setBorder(new EmptyBorder(0, 4, 8, 0));
		column.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(0, 2, 0, 0, accent), new EmptyBorder(0, 8, 0, 0)));
		holder.add(column, BorderLayout.CENTER);
		return holder;
	}

	/** A plain column of rows, full width. */
	private static JPanel column()
	{
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setOpaque(false);
		p.setAlignmentX(LEFT_ALIGNMENT);
		return p;
	}

	/** Which parts of the weapon glow: found automatically, changed in the 3D view or in game. */
	private JPanel glowingPartCard(WeaponSetup s)
	{
		JPanel card = column();
		boolean picking = pick.isPicking(s);
		if (picking)
		{
			// only while picking in game: how it works
			card.add(note("Click parts of your " + s.name + " in game. Green glows."));
		}

		JButton view3d = new JButton("Pick in 3D view");
		view3d.setFocusable(false);
				view3d.addActionListener(e -> openPickWindow(s));
		card.add(fullWidth(view3d));
		card.add(Box.createVerticalStrut(4));

		JButton inGame = new JButton(picking ? "Done picking in game" : "Pick in game");
		inGame.setFocusable(false);
				inGame.addActionListener(e ->
		{
			if (pick.isPicking(s))
			{
				pick.stop();
				showStatus("Done picking.");
			}
			else
			{
				pick.setup = s;
				expanded = s;
				partsOpen = true;
			}
			rebuild();
		});
		card.add(fullWidth(inGame));
		if (picking)
		{
			// while picking in game: does a click make a part glow, or stop it?
			JPanel modes = new JPanel(new GridLayout(1, 2, 4, 0));
			modes.setOpaque(false);
			modes.setAlignmentX(LEFT_ALIGNMENT);
			modes.setMaximumSize(new Dimension(Integer.MAX_VALUE, ROW_H + 4));
			JToggleButton add = new JToggleButton("+ Glow", pick.addMode);
			add.setToolTipText("Click a part to make it glow");
			JToggleButton remove = new JToggleButton("- No glow", !pick.addMode);
			remove.setToolTipText("Click a part to turn it off");
			add.setFocusable(false);
			remove.setFocusable(false);
			// pick one mode; clicking the selected one again switches it off and ends picking
			add.addActionListener(e -> pickMode(s, add.isSelected(), true, remove));
			remove.addActionListener(e -> pickMode(s, remove.isSelected(), false, add));
			modes.add(add);
			modes.add(remove);
			card.add(Box.createVerticalStrut(4));
			card.add(modes);
		}

		boolean changed = !s.extraColors.isEmpty() || !s.ignoreColors.isEmpty() || s.facePicked();
		if (changed)
		{
			JButton reset = new JButton("Back to automatic");
			reset.setFocusable(false);
			reset.setToolTipText("Forget your picks");
			reset.addActionListener(e -> resetParts(s, null));
			card.add(Box.createVerticalStrut(4));
			card.add(fullWidth(reset));
		}

		// how shades are grouped into pickable parts; lower numbers give more, smaller parts
		card.add(Box.createVerticalStrut(6));
		card.add(note("Part grouping"));
		card.add(row("Hue", number(s.groupHue, 0, 32, 1, v ->
		{
			s.groupHue = v;
			regroupPickWindow(s);
		})));
		card.add(row("Saturation", number(s.groupSaturation, 0, 7, 1, v ->
		{
			s.groupSaturation = v;
			regroupPickWindow(s);
		})));
		card.add(row("Grey shades", number(s.groupGrey, 0, 127, 1, v ->
		{
			s.groupGrey = v;
			regroupPickWindow(s);
		})));
		card.add(row("Colour shades", number(s.groupColoured, 0, 127, 1, v ->
		{
			s.groupColoured = v;
			regroupPickWindow(s);
		})));
		return card;
	}

	/** A + / - button changed: switch to that mode, or (if it was switched off) stop picking. */
	private void pickMode(WeaponSetup s, boolean selected, boolean addMode, JToggleButton other)
	{
		if (!selected)
		{
			pick.stop();
			showStatus("Done picking.");
			rebuild();
			return;
		}
		pick.addMode = addMode;
		other.setSelected(false);
	}

	/** Forgets the picked parts (on the game thread, where the effects read them). */
	private void resetParts(WeaponSetup s, Runnable after)
	{
		clientThread.invoke(() ->
		{
			s.extraColors.clear();
			s.ignoreColors.clear();
			s.glowFaces = new ArrayList<>();
			s.glowFacesOf = 0;
			store.save();
			SwingUtilities.invokeLater(() ->
			{
				if (after != null)
				{
					after.run();
				}
				rebuild();
			});
		});
	}

	/**
	 * Opens the 3D picking window with the weapon exactly as your character holds it (the same
	 * faces and colours the effects use). If you're holding it, the effects code copies it; if
	 * not, it's built in your hand for a moment, without equipping it. Never the inventory model:
	 * that uses other colours, so picking on it would be misleading.
	 */
	private void openPickWindow(WeaponSetup s)
	{
		if (s.itemIds.isEmpty())
		{
			return;
		}
		String notHolding = "Couldn't load the " + s.name + ". Log in and try again.";
		clientThread.invoke(() ->
		{
			int equipped = equippedWeaponId();
			if (!s.itemIds.contains(equipped))
			{
				// not holding it: build it as your character would hold it, without equipping it
				int itemId = s.itemIds.get(0);
				Set<Integer> colors = WeaponModel.inventoryColors(client, itemId);
				WeaponModel worn = WeaponModel.worn(client, itemId);
				SwingUtilities.invokeLater(() ->
				{
					if (worn == null)
					{
						showStatus(notHolding);
					}
					else
					{
						showPickWindow(s, worn, colors);
					}
				});
				return;
			}
			Set<Integer> weaponColors = WeaponModel.inventoryColors(client, equipped);
			AtomicBoolean answered = new AtomicBoolean();
			overlay.requestHeldModel(s, held ->
			{
				if (answered.compareAndSet(false, true))
				{
					if (held == null)
					{
						log.info("Mega Megarares: couldn't find the held {} on the character", s.name);
						SwingUtilities.invokeLater(() -> showStatus(notHolding));
					}
					else
					{
						SwingUtilities.invokeLater(() -> showPickWindow(s, held, weaponColors));
					}
				}
			});
			SwingUtilities.invokeLater(() ->
			{
				Timer timeout = new Timer(1000, ev ->
				{
					if (answered.compareAndSet(false, true))
					{
						log.info("Mega Megarares: no copy of the held {} arrived", s.name);
						showStatus(notHolding);
					}
				});
				timeout.setRepeats(false);
				timeout.start();
			});
		});
	}

	/** The grouping steps changed: if this weapon's 3D window is open, show its new parts. */
	private void regroupPickWindow(WeaponSetup s)
	{
		if (pickWindow != null && pickWindow.isDisplayable() && pickSetup == s)
		{
			pickWindow.regroup(s);
		}
	}

	private void showPickWindow(WeaponSetup s, WeaponModel model, Set<Integer> weaponColors)
	{
		if (model == null)
		{
			showStatus("Couldn't load this weapon.");
			return;
		}
		// parts with this weapon's own grouping steps; remembered so a change can regroup
		model.regroup(s);
		pickSetup = s;
		if (pickWindow != null)
		{
			pickWindow.dispose();
		}
		// which faces glow now: the faces picked earlier for this model, or else what the
		// colours select (the same way the effects do), as the starting point for picking
		boolean[] faceOn;
		if (s.facePicked() && s.glowFacesOf == model.faceCount)
		{
			faceOn = PickWindow.mask(model.faceCount, s.glowFaces);
		}
		else
		{
			faceOn = colourFaces(s, model, weaponColors);
		}
		PickWindow[] window = new PickWindow[1];
		window[0] = new PickWindow(SwingUtilities.getWindowAncestor(this), s.name, model, faceOn,
			() ->
			{
				// save the picked faces (on the game thread, where the effects read them)
				List<Integer> picked = PickWindow.onFaces(faceOn);
				int faces = model.faceCount;
				clientThread.invoke(() ->
				{
					boolean wasPicked = s.facePicked();
					s.glowFaces = picked;
					s.glowFacesOf = faces;
					store.save();
					if (!wasPicked)
					{
						// the first pick: the panel now offers "Back to automatic"
						SwingUtilities.invokeLater(this::rebuild);
					}
				});
			},
			() -> resetParts(s, () ->
			{
				boolean[] automatic = colourFaces(s, model, weaponColors);
				System.arraycopy(automatic, 0, faceOn, 0, faceOn.length);
				window[0].refresh();
			}),
			s.viewAngle, WeaponSetup.orMain(s.innerGlowColor, s.palette()));
		pickWindow = window[0];
		expanded = s;
		rebuild();
		pickWindow.setVisible(true);
	}

	/** Faces of this model that glow by colour: the weapon's own colours, plus extra, minus ignored. */
	private static boolean[] colourFaces(WeaponSetup s, WeaponModel model, Set<Integer> weaponColors)
	{
		Set<Integer> colors = new HashSet<>(weaponColors);
		colors.addAll(s.extraColors);
		colors.removeAll(s.ignoreColors);
		boolean[] out = new boolean[model.faceCount];
		for (int i = 0; i < model.faceCount; i++)
		{
			out[i] = colors.contains(model.color[i]);
		}
		return out;
	}

	private static JPanel fullWidth(JComponent c)
	{
		JPanel p = new JPanel(new BorderLayout());
		p.setOpaque(false);
		p.setAlignmentX(LEFT_ALIGNMENT);
		p.setMaximumSize(new Dimension(Integer.MAX_VALUE, ROW_H + 4));
		p.add(c, BorderLayout.CENTER);
		return p;
	}

	private JPanel row(String name, JComponent control)
	{
		return row(name, control, true);
	}

	/** Label on the left, control on the right at a fixed width (or its own size). */
	private JPanel row(String name, JComponent control, boolean fixedWidth)
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setOpaque(false);
		row.setBorder(new EmptyBorder(1, 0, 1, 0));
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, ROW_H + 2));
		JLabel label = new JLabel(name);
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		label.setFont(FontManager.getRunescapeSmallFont());
		row.add(label, BorderLayout.CENTER);
		if (fixedWidth)
		{
			control.setPreferredSize(new Dimension(CONTROL_W, ROW_H - 2));
		}
		row.add(wrapRight(control), BorderLayout.EAST);
		return row;
	}

	private JLabel note(String text)
	{
		JLabel l = new JLabel("<html>" + text + "</html>");
		l.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		l.setFont(FontManager.getRunescapeSmallFont());
		l.setBorder(new EmptyBorder(0, 0, 4, 0));
		l.setAlignmentX(LEFT_ALIGNMENT);
		return l;
	}

	private static JPanel wrapRight(JComponent c)
	{
		JPanel p = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
		p.setOpaque(false);
		p.add(c);
		return p;
	}

	// ---- controls

	private void save(Runnable change)
	{
		change.run();
		store.save();
	}

	private void saveAndRebuild()
	{
		store.save();
		SwingUtilities.invokeLater(this::rebuild);
	}

	private <E> JComboBox<E> combo(E[] values, E value, Consumer<E> onChange)
	{
		JComboBox<E> box = new JComboBox<>(values);
		box.setSelectedItem(value);
		box.setFocusable(false);
		box.addActionListener(e ->
		{
			@SuppressWarnings("unchecked")
			E v = (E) box.getSelectedItem();
			onChange.accept(v);
		});
		return box;
	}

	private JSpinner percent(int value, int min, int max, IntConsumer onChange)
	{
		JSpinner spinner = number(value, min, max, 5, onChange);
		return spinner;
	}

	private JSpinner number(int value, int min, int max, int step, IntConsumer onChange)
	{
		JSpinner spinner = new JSpinner(new SpinnerNumberModel(Math.max(min, Math.min(max, value)), min, max, step));
		spinner.addChangeListener(e ->
		{
			onChange.accept((Integer) spinner.getValue());
			saveTimer.restart();
		});
		return spinner;
	}

	/**
	 * A colour swatch: the colour itself, labelled with its hex code (or a caption), with an
	 * optional revert button. Click it to open RuneLite's colour picker, opacity included.
	 */
	private JComponent swatch(String title, Color color, String caption, Consumer<Color> onPick, Runnable onRevert,
		boolean canRevert, String revertTip)
	{
		JLabel swatch = new JLabel(caption != null ? caption : hex(color), SwingConstants.CENTER);
		swatch.setOpaque(true);
		paintSwatch(swatch, color);
		swatch.setFont(FontManager.getRunescapeSmallFont());
		swatch.setBorder(BorderFactory.createLineBorder(ColorScheme.DARKER_GRAY_COLOR));
		swatch.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		swatch.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				RuneliteColorPicker picker = colorPickerManager.create(MegaMegararesPanel.this, color, title, false);
				picker.setLocationRelativeTo(swatch);
				picker.setOnColorChange(c ->
				{
					paintSwatch(swatch, c);
					swatch.setText(hex(c));
				});
				picker.setOnClose(c ->
				{
					// closed without a change: leave the setting as it was (e.g. still on the theme)
					if (!c.equals(color))
					{
						onPick.accept(c);
					}
				});
				picker.setVisible(true);
			}
		});

		JPanel p = new JPanel(new BorderLayout(2, 0));
		p.setOpaque(false);
		p.add(swatch, BorderLayout.CENTER);
		// always there, so every colour row looks the same; greyed out when already on the theme
		JButton revert = PanelIcons.button(PanelIcons::revert, canRevert ? revertTip : "Using theme colour");
		revert.setDisabledIcon(PanelIcons.revert(ColorScheme.MEDIUM_GRAY_COLOR));
		revert.setEnabled(canRevert);
		revert.addActionListener(e -> onRevert.run());
		p.add(revert, BorderLayout.EAST);
		return p;
	}

	/** A part's own colour, or the theme colour (shown as "Theme") when it has none. */
	private JComponent partSwatch(String title, Integer own, WeaponSetup s, Consumer<Integer> set)
	{
		Color shown = WeaponSetup.orMain(own, s.palette());
		return swatch(title, shown, own == null ? "Theme" : null, picked ->
		{
			set.accept(picked.getRGB());
			saveAndRebuild();
		}, () ->
		{
			set.accept(null);
			saveAndRebuild();
		}, own != null, "Use theme colour");
	}

	private static void paintSwatch(JLabel swatch, Color c)
	{
		// show the colour over the panel's grey, so see-through colours look see-through
		Color bg = ColorScheme.DARK_GRAY_COLOR;
		float a = c.getAlpha() / 255f;
		Color mixed = new Color(
			Math.round(c.getRed() * a + bg.getRed() * (1 - a)),
			Math.round(c.getGreen() * a + bg.getGreen() * (1 - a)),
			Math.round(c.getBlue() * a + bg.getBlue() * (1 - a)));
		swatch.setBackground(mixed);
		double luma = 0.299 * mixed.getRed() + 0.587 * mixed.getGreen() + 0.114 * mixed.getBlue();
		swatch.setForeground(luma > 140 ? Color.BLACK : Color.WHITE);
	}

	private static String hex(Color c)
	{
		return "#" + ColorUtil.colorToAlphaHexCode(c).toUpperCase();
	}
}
