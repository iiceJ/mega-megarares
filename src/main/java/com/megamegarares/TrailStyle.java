package com.megamegarares;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum TrailStyle
{
	NEON("Neon"),
	SOFT("Soft"),
	SMOKE("Smoke"),
	/** A ribbon between the blade's tip and heel (saved under its old name, Afterimage). */
	AFTERIMAGE("Ribbon");

	private final String name;

	@Override
	public String toString()
	{
		return name;
	}
}
