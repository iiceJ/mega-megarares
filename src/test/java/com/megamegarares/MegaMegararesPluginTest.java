package com.megamegarares;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class MegaMegararesPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(MegaMegararesPlugin.class);
		RuneLite.main(args);
	}
}
