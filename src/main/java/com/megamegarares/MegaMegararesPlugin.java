package com.megamegarares;

import com.google.inject.Injector;
import com.google.inject.Provides;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.HitsplatID;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;

@PluginDescriptor(
	name = "Mega Megarares",
	description = "Make your megarares look more mega: glowing auras, particles, sparks and trails.",
	tags = {"weapon", "particles", "glow", "cosmetic", "megarare", "scythe", "twisted bow", "shadow", "obligator", "scy", "tbow", "gator", "trail", "sparks", "aura", "sang", "holy", "sanguine"}
)
public class MegaMegararesPlugin extends Plugin
{
	@Inject
	private OverlayManager overlayManager;

	@Inject
	private WeaponTrackerOverlay overlay;

	@Inject
	private SetupStore setupStore;

	@Inject
	private Injector injector;

	/**
	 * Built in startUp, not injected: plugins are made before RuneLite's dark theme is on, and a
	 * panel made then keeps the plain Java scrollbar.
	 */
	private MegaMegararesPanel panel;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private PickState pick;

	@Inject
	private MegaMegararesConfig config;

	@Inject
	private MouseManager mouseManager;

	@Inject
	private ClientThread clientThread;

	@Inject
	private EventBus eventBus;

	@Inject
	private WeaponFaceFinder weaponFaceFinder;

	private NavigationButton navButton;

	@Inject
	private Client client;

	/** The megarare you held last tick, so the panel only hears about changes. */
	private WeaponSetup held;

	/**
	 * While picking, a left click on the weapon switches that part's glow. Only that click is kept
	 * from the game (so you don't walk away); every other click works as normal.
	 */
	private final MouseAdapter pickMouse = new MouseAdapter()
	{
		@Override
		public MouseEvent mousePressed(MouseEvent e)
		{
			WeaponSetup setup = pick.setup;
			Set<Integer> shades = pick.hoveredColors;
			if (setup == null || pick.hoveredColor < 0 || shades.isEmpty() || !SwingUtilities.isLeftMouseButton(e))
			{
				return e;
			}
			// + mode makes the part (every shade of it) glow, - mode stops it; parts already
			// in that state are left alone
			boolean on = pick.addMode;
			if (pick.byFace)
			{
				// the glow is picked by face: switch exactly the hovered part's faces
				List<Integer> faces = pick.hoveredFaces;
				clientThread.invoke(() ->
				{
					TreeSet<Integer> picked = new TreeSet<>(setup.glowFaces);
					if (on)
					{
						picked.addAll(faces);
					}
					else
					{
						picked.removeAll(faces);
					}
					setup.glowFaces = new ArrayList<>(picked);
					setupStore.save();
					Runnable refresh = pick.onChange;
					if (refresh != null)
					{
						SwingUtilities.invokeLater(refresh);
					}
				});
				e.consume();
				return e;
			}
			Set<Integer> glowingNow = pick.glowing;
			clientThread.invoke(() ->
			{
				for (int color : shades)
				{
					if (glowingNow.contains(color) != on)
					{
						PickState.toggle(setup, color, glowingNow.contains(color));
					}
				}
				setupStore.save();
				Runnable refresh = pick.onChange;
				if (refresh != null)
				{
					SwingUtilities.invokeLater(refresh);
				}
			});
			e.consume();
			return e;
		}

		@Override
		public MouseEvent mouseReleased(MouseEvent e)
		{
			return swallowIfOnWeapon(e);
		}

		@Override
		public MouseEvent mouseClicked(MouseEvent e)
		{
			return swallowIfOnWeapon(e);
		}

		private MouseEvent swallowIfOnWeapon(MouseEvent e)
		{
			if (pick.setup != null && pick.hoveredColor >= 0 && SwingUtilities.isLeftMouseButton(e))
			{
				e.consume();
			}
			return e;
		}
	};

	@Provides
	MegaMegararesConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(MegaMegararesConfig.class);
	}

	@Override
	protected void startUp()
	{
		setupStore.load();
		panel = injector.getInstance(MegaMegararesPanel.class);
		panel.rebuild();
		navButton = NavigationButton.builder()
			.tooltip("Mega Megarares")
			.icon(icon())
			.priority(8)
			.panel(panel)
			.build();
		if (config.showPanel())
		{
			clientToolbar.addNavigation(navButton);
		}
		overlayManager.add(overlay);
		mouseManager.registerMouseListener(pickMouse);
		eventBus.register(weaponFaceFinder);
	}

	@Override
	protected void shutDown()
	{
		mouseManager.unregisterMouseListener(pickMouse);
		eventBus.unregister(weaponFaceFinder);
		weaponFaceFinder.reset();
		SwingUtilities.invokeLater(panel::close);
		pick.stop();
		overlayManager.remove(overlay);
		overlay.reset();
		clientToolbar.removeNavigation(navButton);
		navButton = null;
		held = null;
	}

	/** You picked up or put away a megarare: the panel opens it and marks it. */
	@Subscribe
	public void onGameTick(GameTick tick)
	{
		WeaponSetup now = setupStore.find(WeaponTrackerOverlay.equippedWeaponId(client.getLocalPlayer()));
		if (now != held)
		{
			held = now;
			SwingUtilities.invokeLater(() -> panel.setHeld(now));
		}
	}

	/** Your hits on others: sparks can fly there (the game marks max hits with their own hitsplat). */
	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		if (!event.getHitsplat().isMine() || event.getActor() == client.getLocalPlayer())
		{
			return;
		}
		switch (event.getHitsplat().getHitsplatType())
		{
			case HitsplatID.DAMAGE_MAX_ME:
			case HitsplatID.DAMAGE_MAX_ME_CYAN:
			case HitsplatID.DAMAGE_MAX_ME_ORANGE:
			case HitsplatID.DAMAGE_MAX_ME_YELLOW:
			case HitsplatID.DAMAGE_MAX_ME_WHITE:
			case HitsplatID.DAMAGE_MAX_ME_POISE:
				overlay.hit(event.getActor(), true);
				break;
			default:
				overlay.hit(event.getActor(), false);
				break;
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!SetupStore.GROUP.equals(event.getGroup()) || navButton == null)
		{
			return;
		}
		String key = event.getKey();
		if (MegaMegararesConfig.SHOW_PANEL.equals(key))
		{
			SwingUtilities.invokeLater(() ->
			{
				if (navButton == null)
				{
					return;
				}
				if (config.showPanel())
				{
					clientToolbar.addNavigation(navButton);
				}
				else
				{
					pick.stop();
					panel.closePickWindow();
					clientToolbar.removeNavigation(navButton);
				}
			});
		}
		else if (key != null && key.endsWith("Enabled"))
		{
			// a megarare was switched in the plugin settings: show it in the panel too
			SwingUtilities.invokeLater(panel::rebuild);
		}
	}

	/** A small glowing green orb for the sidebar button. */
	private static BufferedImage icon()
	{
		BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		// three orbs: green, red and gold
		iconOrb(g, 4.5f, 11f, new Color(90, 230, 70));
		iconOrb(g, 11.5f, 11f, new Color(235, 60, 60));
		iconOrb(g, 8f, 4.5f, new Color(240, 185, 60));
		g.dispose();
		return img;
	}

	/** One glowing orb of the sidebar icon. */
	private static void iconOrb(Graphics2D g, float x, float y, Color c)
	{
		float r = 2.4f;
		g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
		g.fill(new Ellipse2D.Float(x - r * 2f, y - r * 2f, r * 4f, r * 4f));
		g.setColor(c);
		g.fill(new Ellipse2D.Float(x - r, y - r, r * 2f, r * 2f));
		g.setColor(new Color(255, 255, 230));
		g.fill(new Ellipse2D.Float(x - r * 0.45f, y - r * 0.45f, r * 0.9f, r * 0.9f));
	}
}
