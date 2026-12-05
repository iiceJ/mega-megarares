package com.megamegarares;

import lombok.RequiredArgsConstructor;

/**
 * Where a bow or staff (Twisted bow, Tumeken's shadow) throws its sparks: off the weapon as each
 * shot is fired, at the target as it's hit, or both. Shown in the panel; saved as the two switches
 * {@link WeaponSetup#shotSparks} and {@link WeaponSetup#targetSparks}.
 */
@RequiredArgsConstructor
enum SparksAt
{
	WEAPON("Weapon", true, false),
	TARGET("Target", false, true),
	BOTH("Both", true, true);

	private final String name;
	final boolean weapon;
	final boolean target;

	static SparksAt of(WeaponSetup s)
	{
		if (s.shotSparks && !s.targetSparks)
		{
			return WEAPON;
		}
		return s.shotSparks ? BOTH : TARGET;
	}

	@Override
	public String toString()
	{
		return name;
	}
}
