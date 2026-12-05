package com.megamegarares;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum EmberDesign
{
	CINDERS("Cinders", 1.0f),
	WISPS("Wisps", 0.45f),
	FIREFLIES("Fireflies", 0.5f),
	DRIPS("Drips", 0.5f);

	private final String name;
	/** Spawn rate compared to cinders, so every design looks about as busy. */
	private final float rate;

	@Override
	public String toString()
	{
		return name;
	}
}
