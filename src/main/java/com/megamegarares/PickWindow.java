package com.megamegarares;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JToggleButton;
import javax.swing.ScrollPaneConstants;
import javax.swing.Scrollable;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

/**
 * "Pick glowing part" in a window: the weapon in 3D, where you choose exactly which faces glow.
 * Tools: a whole Piece (a separate mesh, like a lamp), a Colour part, or a round Brush; each in
 * + (glow) or - (no glow) mode. The list on the right does the same per piece or colour.
 * Changes show in game straight away.
 */
final class PickWindow extends JDialog
{
	private final ModelViewer viewer;
	private final WeaponModel model;
	/** Which faces glow (positions within the weapon's model); shared with the viewer. */
	private final boolean[] faceOn;
	private final Runnable onChanged;
	private final JLabel hint = new JLabel();
	private final JPanel partList = new JPanel();

	// the list's groups: pieces first, then colour parts, each as its faces
	private final Map<String, boolean[]> groups = new LinkedHashMap<>();
	private final Map<String, Color> swatch = new HashMap<>();

	/**
	 * @param faceOn    which faces glow now; changed in place by the window
	 * @param onChanged called after the glowing faces changed (save them)
	 * @param onReset   "Back to automatic": the caller resets faceOn and calls {@link #refresh()}
	 */
	PickWindow(Window owner, String weaponName, WeaponModel model, boolean[] faceOn, Runnable onChanged, Runnable onReset,
		Integer viewAngle, Color glow)
	{
		super(owner, "Glowing parts: " + weaponName, ModalityType.MODELESS);
		this.model = model;
		this.faceOn = faceOn;
		this.onChanged = onChanged;
		buildGroups();

		getContentPane().setBackground(ColorScheme.DARK_GRAY_COLOR);
		setLayout(new BorderLayout());

		viewer = new ModelViewer(model, faceOn, this::changed, this::showHint, viewAngle, glow);
		viewer.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, ColorScheme.MEDIUM_GRAY_COLOR));

		// top: the tool, + / - and All / None
		JPanel north = new JPanel();
		north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.setBorder(new EmptyBorder(6, 8, 6, 8));

		JPanel toolRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		toolRow.setOpaque(false);
		toolRow.setAlignmentX(LEFT_ALIGNMENT);
		toolRow.add(caption("Tool"));
		JToggleButton piece = toggle("Piece", "A whole piece, like the blade", true);
		JToggleButton colour = toggle("Colour", "Everything in one colour", false);
		JToggleButton detail = toggle("Detail", "One colour within one piece", false);
		JToggleButton brush = toggle("Brush", "Paint with a brush", false);
		ButtonGroup tools = new ButtonGroup();
		tools.add(piece);
		tools.add(colour);
		tools.add(detail);
		tools.add(brush);
		JSpinner size = new JSpinner(new SpinnerNumberModel(14, 2, 60, 2));
		size.setToolTipText("Brush size");
		size.setVisible(false);
		size.addChangeListener(e -> viewer.setBrushRadius((Integer) size.getValue()));
		piece.addActionListener(e ->
		{
			viewer.setTool(ModelViewer.Tool.PIECE);
			size.setVisible(false);
		});
		colour.addActionListener(e ->
		{
			viewer.setTool(ModelViewer.Tool.COLOUR);
			size.setVisible(false);
		});
		detail.addActionListener(e ->
		{
			viewer.setTool(ModelViewer.Tool.DETAIL);
			size.setVisible(false);
		});
		brush.addActionListener(e ->
		{
			viewer.setTool(ModelViewer.Tool.BRUSH);
			size.setVisible(true);
			toolRow.revalidate();
		});
		toolRow.add(piece);
		toolRow.add(colour);
		toolRow.add(detail);
		toolRow.add(brush);
		toolRow.add(size);
		north.add(toolRow);
		north.add(Box.createVerticalStrut(4));

		JPanel modeRow = new JPanel(new BorderLayout());
		modeRow.setOpaque(false);
		modeRow.setAlignmentX(LEFT_ALIGNMENT);
		JPanel modes = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		modes.setOpaque(false);
		JToggleButton add = toggle("+ Glow", "Make faces glow", true);
		JToggleButton remove = toggle("- No glow", "Turn faces off", false);
		ButtonGroup modeGroup = new ButtonGroup();
		modeGroup.add(add);
		modeGroup.add(remove);
		add.addActionListener(e -> viewer.setAddMode(true));
		remove.addActionListener(e -> viewer.setAddMode(false));
		modes.add(add);
		modes.add(remove);
		modeRow.add(modes, BorderLayout.WEST);
		JPanel bulk = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
		bulk.setOpaque(false);
		JButton all = new JButton("All");
		all.setFocusable(false);
		all.addActionListener(e -> setAll(true));
		JButton none = new JButton("None");
		none.setFocusable(false);
		none.addActionListener(e -> setAll(false));
		bulk.add(all);
		bulk.add(none);
		modeRow.add(bulk, BorderLayout.EAST);
		north.add(modeRow);

		JLabel note = new JLabel("Drag on the weapon to paint. Drag the background to turn, scroll to zoom.");
		note.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		note.setFont(FontManager.getRunescapeSmallFont());
		note.setBorder(new EmptyBorder(6, 0, 0, 0));
		note.setAlignmentX(LEFT_ALIGNMENT);
		north.add(note);
		add(north, BorderLayout.NORTH);

		// the 3D view in the middle, the list of pieces and colours on the right
		partList.setLayout(new BoxLayout(partList, BoxLayout.Y_AXIS));
		partList.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JPanel listHolder = new FitWidthPanel();
		listHolder.setBackground(ColorScheme.DARK_GRAY_COLOR);
		listHolder.add(partList, BorderLayout.NORTH);
		JScrollPane scroll = new JScrollPane(listHolder, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
			ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.setBorder(BorderFactory.createMatteBorder(1, 1, 1, 0, ColorScheme.MEDIUM_GRAY_COLOR));
		scroll.setPreferredSize(new Dimension(240, 300));
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		rebuildList();

		JPanel center = new JPanel(new BorderLayout());
		center.setBackground(ColorScheme.DARK_GRAY_COLOR);
		center.add(viewer, BorderLayout.CENTER);
		center.add(scroll, BorderLayout.EAST);
		add(center, BorderLayout.CENTER);

		// bottom: what's going on, Back to automatic, Done
		JPanel bottom = new JPanel(new BorderLayout(6, 0));
		bottom.setBackground(ColorScheme.DARK_GRAY_COLOR);
		bottom.setBorder(new EmptyBorder(6, 8, 6, 8));
		hint.setFont(FontManager.getRunescapeSmallFont());
		bottom.add(hint, BorderLayout.CENTER);
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
		buttons.setOpaque(false);
		JButton reset = new JButton("Back to automatic");
		reset.setFocusable(false);
		reset.setToolTipText("Forget your picks");
		reset.addActionListener(e -> onReset.run());
		JButton done = new JButton("Done");
		done.setFocusable(false);
		done.addActionListener(e -> dispose());
		buttons.add(reset);
		buttons.add(done);
		bottom.add(buttons, BorderLayout.EAST);
		add(bottom, BorderLayout.SOUTH);
		setDefaultCloseOperation(DISPOSE_ON_CLOSE);

		showHint();
		pack();
		setMinimumSize(getSize());
		setLocationRelativeTo(owner);
	}

	/** The glowing faces changed from outside (e.g. Back to automatic): redraw everything. */
	void refresh()
	{
		viewer.refresh();
		rebuildList();
	}

	/** The colour grouping steps changed: show the new parts in the 3D view and the list. */
	void regroup(WeaponSetup s)
	{
		model.regroup(s);
		groups.clear();
		swatch.clear();
		buildGroups();
		rebuildList();
		viewer.regrouped();
		showHint();
	}

	private void changed()
	{
		onChanged.run();
		rebuildList();
		showHint();
	}

	private void setAll(boolean on)
	{
		for (int i = 0; i < faceOn.length; i++)
		{
			if (model.transparency[i] < 254)
			{
				faceOn[i] = on;
			}
		}
		viewer.refresh();
		changed();
	}

	/**
	 * Pieces (biggest first), then colour parts, then details (each colour within a piece made of
	 * several colours, e.g. a lamp's bottle apart from its cage), each as a face mask.
	 */
	private void buildGroups()
	{
		Map<Integer, Integer> pieceNumbers = addGroups("Piece", model.piece);
		addGroups("Colour", model.part);
		addDetails(pieceNumbers);
	}

	private void addDetails(Map<Integer, Integer> pieceNumbers)
	{
		// faces per piece, split by colour part
		Map<Integer, Map<Integer, List<Integer>>> byPiece = new HashMap<>();
		for (int i = 0; i < model.faceCount; i++)
		{
			if (model.transparency[i] < 254)
			{
				byPiece.computeIfAbsent(model.piece[i], k -> new HashMap<>())
					.computeIfAbsent(model.part[i], k -> new ArrayList<>()).add(i);
			}
		}
		List<Integer> pieces = new ArrayList<>(byPiece.keySet());
		pieces.sort((x, y) -> Integer.compare(pieceNumbers.getOrDefault(x, 0), pieceNumbers.getOrDefault(y, 0)));
		for (int pieceId : pieces)
		{
			Map<Integer, List<Integer>> parts = byPiece.get(pieceId);
			if (parts.size() < 2)
			{
				// a one-colour piece is already in the Pieces list
				continue;
			}
			List<List<Integer>> sorted = new ArrayList<>(parts.values());
			sorted.sort((x, y) -> Integer.compare(y.size(), x.size()));
			int number = 1;
			for (List<Integer> faces : sorted)
			{
				addGroup("Detail Piece " + pieceNumbers.get(pieceId) + " - colour " + number++ + "  (" + faces.size() + ")", faces);
			}
		}
	}

	/** Adds one list row's group of faces, with a swatch of its most common shade. */
	private void addGroup(String name, List<Integer> faces)
	{
		boolean[] mask = new boolean[model.faceCount];
		Map<Integer, Integer> shades = new HashMap<>();
		for (int i : faces)
		{
			mask[i] = true;
			shades.merge(model.color[i], 1, Integer::sum);
		}
		groups.put(name, mask);
		int main = Collections.max(shades.entrySet(), Map.Entry.comparingByValue()).getKey();
		swatch.put(name, WeaponTrackerOverlay.hslToColor(main));
	}

	/** Adds a list row per group (biggest first); returns group id -> its number in the list. */
	private Map<Integer, Integer> addGroups(String kind, int[] groupOf)
	{
		Map<Integer, List<Integer>> faces = new HashMap<>();
		for (int i = 0; i < model.faceCount; i++)
		{
			if (model.transparency[i] < 254)
			{
				faces.computeIfAbsent(groupOf[i], k -> new ArrayList<>()).add(i);
			}
		}
		List<Map.Entry<Integer, List<Integer>>> sorted = new ArrayList<>(faces.entrySet());
		sorted.sort((x, y) -> Integer.compare(y.getValue().size(), x.getValue().size()));
		Map<Integer, Integer> numbers = new HashMap<>();
		int number = 1;
		for (Map.Entry<Integer, List<Integer>> e : sorted)
		{
			numbers.put(e.getKey(), number);
			addGroup(kind + " " + number++ + "  (" + e.getValue().size() + ")", e.getValue());
		}
		return numbers;
	}

	/** One row per piece or colour part: swatch, name, and a switch (on, partly, off). */
	private void rebuildList()
	{
		partList.removeAll();
		String section = null;
		for (Map.Entry<String, boolean[]> e : groups.entrySet())
		{
			String name = e.getKey();
			String kind = name.substring(0, name.indexOf(' '));
			if (!kind.equals(section))
			{
				section = kind;
				JLabel head = new JLabel(kind.equals("Piece") ? "Pieces" : kind.equals("Colour") ? "Colours" : "Details");
				head.setFont(FontManager.getRunescapeBoldFont());
				head.setForeground(Color.WHITE);
				head.setBorder(new EmptyBorder(6, 6, 3, 6));
				head.setAlignmentX(LEFT_ALIGNMENT);
				partList.add(head);
			}
			partList.add(row(name, e.getValue()));
		}
		partList.revalidate();
		partList.repaint();
	}

	private JPanel row(String name, boolean[] mask)
	{
		int on = 0;
		int total = 0;
		for (int i = 0; i < mask.length; i++)
		{
			if (mask[i])
			{
				total++;
				if (faceOn[i])
				{
					on++;
				}
			}
		}
		boolean allOn = on == total && total > 0;
		boolean partly = on > 0 && !allOn;

		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(0, 0, 1, 0, ColorScheme.DARK_GRAY_COLOR),
			new EmptyBorder(4, 6, 4, 6)));
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

		JLabel chip = new JLabel();
		chip.setOpaque(true);
		chip.setBackground(swatch.get(name));
		chip.setPreferredSize(new Dimension(14, 14));
		chip.setBorder(BorderFactory.createLineBorder(on > 0 ? Color.WHITE : ColorScheme.MEDIUM_GRAY_COLOR));
		row.add(chip, BorderLayout.WEST);

		JLabel label = new JLabel(name.substring(name.indexOf(' ') + 1) + (partly ? " - partly" : ""));
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(on > 0 ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
		row.add(label, BorderLayout.CENTER);

		row.add(new ToggleSwitch(on > 0, allOn ? "Click to turn off" : "Click to make it glow",
			v -> setGroup(mask, !allOn)), BorderLayout.EAST);

		// the whole row works (name and swatch included) and reacts on press
		MouseAdapter rowMouse = new MouseAdapter()
		{
			@Override
			public void mouseEntered(MouseEvent e)
			{
				row.setBackground(ColorScheme.DARKER_GRAY_HOVER_COLOR);
				viewer.highlight(mask);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				Point p = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), row);
				if (!row.contains(p))
				{
					row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
					viewer.highlight(null);
				}
			}

			@Override
			public void mousePressed(MouseEvent e)
			{
				if (SwingUtilities.isLeftMouseButton(e))
				{
					setGroup(mask, !allOn);
				}
			}
		};
		row.addMouseListener(rowMouse);
		chip.addMouseListener(rowMouse);
		label.addMouseListener(rowMouse);
		return row;
	}

	private void setGroup(boolean[] mask, boolean on)
	{
		for (int i = 0; i < mask.length; i++)
		{
			if (mask[i])
			{
				faceOn[i] = on;
			}
		}
		viewer.refresh();
		changed();
	}

	private void showHint()
	{
		if (viewer == null)
		{
			return;
		}
		int count = viewer.hoverCount();
		if (count > 0)
		{
			boolean allOn = viewer.hoverAllOn();
			hint.setForeground(new Color(255, 220, 80));
			if (viewer.isAddMode())
			{
				hint.setText(allOn ? "Already glows" : "Click to make " + count + " faces glow");
			}
			else
			{
				hint.setText("Click to turn off " + count + " faces");
			}
			return;
		}
		int on = 0;
		int total = 0;
		for (int i = 0; i < faceOn.length; i++)
		{
			if (model.transparency[i] < 254)
			{
				total++;
				if (faceOn[i])
				{
					on++;
				}
			}
		}
		hint.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		hint.setText(on + " of " + total + " faces glow");
	}

	private JLabel caption(String text)
	{
		JLabel l = new JLabel(text);
		l.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		l.setFont(FontManager.getRunescapeSmallFont());
		return l;
	}

	private static JToggleButton toggle(String text, String tooltip, boolean selected)
	{
		JToggleButton b = new JToggleButton(text, selected);
		b.setToolTipText(tooltip);
		b.setFocusable(false);
		return b;
	}

	/** Positions of the glowing faces, for saving. */
	static List<Integer> onFaces(boolean[] faceOn)
	{
		List<Integer> out = new ArrayList<>();
		for (int i = 0; i < faceOn.length; i++)
		{
			if (faceOn[i])
			{
				out.add(i);
			}
		}
		return out;
	}

	/** Unused faces stay off; keeps the mask the same length as the model. */
	static boolean[] mask(int faceCount, List<Integer> on)
	{
		boolean[] out = new boolean[faceCount];
		Arrays.fill(out, false);
		for (int i : on)
		{
			if (i >= 0 && i < faceCount)
			{
				out[i] = true;
			}
		}
		return out;
	}

	/** Holds the list at the width it is given (long names shorten), so switches never run off the edge. */
	private static final class FitWidthPanel extends JPanel implements Scrollable
	{
		FitWidthPanel()
		{
			super(new BorderLayout());
		}

		@Override
		public Dimension getPreferredScrollableViewportSize()
		{
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction)
		{
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction)
		{
			return visible.height;
		}

		@Override
		public boolean getScrollableTracksViewportWidth()
		{
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight()
		{
			return false;
		}
	}
}
