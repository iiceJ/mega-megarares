package com.megamegarares;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.kit.KitType;

/**
 * A copy of a weapon's 3D model for the picking window, so it can be drawn away from the game
 * thread. Preferably the weapon as held by your character (exactly the colours the game uses);
 * otherwise the item's inventory model.
 */
final class WeaponModel
{
	final int vertexCount;
	final float[] x;
	final float[] y;
	final float[] z;
	final int faceCount;
	final int[] a;
	final int[] b;
	final int[] c;
	/** Colour number per face, the same numbers the glowing-part lists use. */
	final int[] color;
	/** 0 = solid, 255 = invisible. */
	final int[] transparency;
	/**
	 * Part per face: faces whose colours differ only in brightness (shades of one colour) form
	 * one part, so picking the gems picks every gem shade at once. Set by {@link #regroup}.
	 */
	int[] part;
	/** Piece per face: faces joined by shared corners (the separate meshes the weapon is made of). */
	final int[] piece;

	private WeaponModel(float[] x, float[] y, float[] z, int[] a, int[] b, int[] c, int[] color, int[] transparency)
	{
		this.vertexCount = x.length;
		this.x = x;
		this.y = y;
		this.z = z;
		this.faceCount = a.length;
		this.a = a;
		this.b = b;
		this.c = c;
		this.color = color;
		this.transparency = transparency;
		this.piece = pieces(x.length, a, b, c);
	}

	/** Splits the faces into pieces of connected faces; the id is the piece's root corner. */
	private static int[] pieces(int vertexCount, int[] a, int[] b, int[] c)
	{
		int[] parent = new int[vertexCount];
		for (int v = 0; v < vertexCount; v++)
		{
			parent[v] = v;
		}
		for (int i = 0; i < a.length; i++)
		{
			join(parent, a[i], b[i]);
			join(parent, a[i], c[i]);
		}
		int[] out = new int[a.length];
		for (int i = 0; i < a.length; i++)
		{
			out[i] = root(parent, a[i]);
		}
		return out;
	}

	private static void join(int[] parent, int x, int y)
	{
		int rx = root(parent, x);
		int ry = root(parent, y);
		if (rx != ry)
		{
			parent[ry] = rx;
		}
	}

	private static int root(int[] parent, int v)
	{
		while (parent[v] != v)
		{
			parent[v] = parent[parent[v]];
			v = parent[v];
		}
		return v;
	}

	/** Groups this model's colours into parts again, with a weapon's own grouping steps. */
	void regroup(WeaponSetup s)
	{
		List<Integer> distinct = new ArrayList<>();
		for (int col : color)
		{
			distinct.add(col);
		}
		Map<Integer, Integer> groups = ColorGroups.group(distinct, s);
		int[] parts = new int[color.length];
		for (int i = 0; i < color.length; i++)
		{
			parts[i] = groups.get(color[i]);
		}
		part = parts;
	}

	/** A colour's family (hue and saturation, ignoring brightness), for telling weapon pieces apart. */
	static int partOf(int color)
	{
		return (color & 0xFFFF) >> 7;
	}

	/** Every colour number on the item's inventory model, with its recolours. Client thread. */
	static Set<Integer> inventoryColors(Client client, int itemId)
	{
		Set<Integer> set = new HashSet<>();
		if (itemId < 0)
		{
			return set;
		}
		ItemComposition item = client.getItemDefinition(itemId);
		ModelData data = client.loadModelData(item.getInventoryModel());
		if (data == null || data.getFaceColors() == null)
		{
			return set;
		}
		short[] from = item.getColorToReplace();
		short[] to = item.getColorToReplaceWith();
		for (short c : data.getFaceColors())
		{
			short mapped = c;
			if (from != null && to != null)
			{
				for (int i = 0; i < from.length && i < to.length; i++)
				{
					if (from[i] == c)
					{
						mapped = to[i];
						break;
					}
				}
			}
			set.add(mapped & 0xFFFF);
		}
		return set;
	}

	/**
	 * Any weapon exactly as your character would hold it, without equipping it: builds your
	 * character's model without a weapon and with this one (between frames, so it never shows),
	 * then copies the faces that the weapon adds. Your real gear is put straight back.
	 * Client thread; null if it can't be built.
	 */
	static WeaponModel worn(Client client, int itemId)
	{
		Player player = client.getLocalPlayer();
		PlayerComposition comp = player == null ? null : player.getPlayerComposition();
		if (comp == null)
		{
			return null;
		}
		int[] equipment = comp.getEquipmentIds();
		int slot = KitType.WEAPON.getIndex();
		int real = equipment[slot];
		try
		{
			equipment[slot] = 0;
			comp.setHash();
			Model without = player.getModel();
			if (without == null)
			{
				return null;
			}
			// copy what we need before building the next model (the game may reuse the same buffers)
			int facesWithout = without.getFaceCount();
			int[] indicesWithout = Arrays.copyOf(without.getFaceIndices1(), facesWithout);
			int[] colorsWithout = colors(without, facesWithout);

			equipment[slot] = itemId + PlayerComposition.ITEM_OFFSET;
			comp.setHash();
			Model with = player.getModel();
			if (with == null)
			{
				return null;
			}
			int facesWith = with.getFaceCount();
			int added = facesWith - facesWithout;
			if (added <= 0)
			{
				return null;
			}
			int[] indicesWith = with.getFaceIndices1();
			int[] colorsWith = colors(with, facesWith);
			int start = 0;
			while (start < facesWithout && indicesWith[start] == indicesWithout[start] && colorsWith[start] == colorsWithout[start])
			{
				start++;
			}
			boolean[] own = new boolean[facesWith];
			for (int i = start; i < start + added && i < facesWith; i++)
			{
				own[i] = true;
			}
			return copy(with, own);
		}
		finally
		{
			equipment[slot] = real;
			comp.setHash();
		}
	}

	private static int[] colors(Model model, int faces)
	{
		short[] unlit = model.getUnlitFaceColors();
		int[] lit = model.getFaceColors1();
		int[] out = new int[faces];
		for (int i = 0; i < faces; i++)
		{
			out[i] = unlit != null && i < unlit.length ? unlit[i] & 0xFFFF : lit[i];
		}
		return out;
	}

	/**
	 * Copies the given faces of a live model (and the corners they use): the weapon as held, which
	 * the overlay finds every frame, or as built by {@link #worn}. Client thread.
	 */
	static WeaponModel copy(Model model, boolean[] own)
	{
		int faces = model.getFaceCount();
		int verts = model.getVerticesCount();
		int[] f1 = model.getFaceIndices1();
		int[] f2 = model.getFaceIndices2();
		int[] f3 = model.getFaceIndices3();
		short[] unlit = model.getUnlitFaceColors();
		int[] lit3 = model.getFaceColors3();
		int[] lit = model.getFaceColors1();
		// copy the weapon's faces and the corners they use
		int[] remap = new int[verts];
		Arrays.fill(remap, -1);
		float[] mx = model.getVerticesX();
		float[] my = model.getVerticesY();
		float[] mz = model.getVerticesZ();
		byte[] alpha = model.getFaceTransparencies();
		int count = 0;
		int nv = 0;
		for (int i = 0; i < faces; i++)
		{
			if (own[i])
			{
				count++;
			}
		}
		float[] x = new float[verts];
		float[] y = new float[verts];
		float[] z = new float[verts];
		int[] a = new int[count];
		int[] b = new int[count];
		int[] c = new int[count];
		int[] color = new int[count];
		int[] transparency = new int[count];
		int f = 0;
		for (int i = 0; i < faces; i++)
		{
			if (!own[i])
			{
				continue;
			}
			int[] corners = {f1[i], f2[i], f3[i]};
			for (int k = 0; k < 3; k++)
			{
				int v = corners[k];
				if (remap[v] < 0)
				{
					remap[v] = nv;
					x[nv] = mx[v];
					y[nv] = my[v];
					z[nv] = mz[v];
					nv++;
				}
			}
			a[f] = remap[f1[i]];
			b[f] = remap[f2[i]];
			c[f] = remap[f3[i]];
			color[f] = unlit != null && i < unlit.length ? unlit[i] & 0xFFFF : lit[i];
			// hidden faces stay in the list (so positions match the game's model) but are never drawn
			boolean hidden = lit3 != null && lit3[i] == -2;
			transparency[f] = hidden ? 255 : alpha == null ? 0 : alpha[i] & 0xFF;
			f++;
		}
		return new WeaponModel(Arrays.copyOf(x, nv), Arrays.copyOf(y, nv), Arrays.copyOf(z, nv),
			a, b, c, color, transparency);
	}
}
