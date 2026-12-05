package com.megamegarares;

/**
 * One ember or spark.
 *
 * <p>It moves on a small upright sheet in the game world, placed where it was released and facing
 * the camera as it was then. {@code x}/{@code y} are its position on that sheet in pixels (as they
 * looked at release, y pointing down), so the motion code can stay simple and 2D. Each frame the
 * point on the sheet is turned into a 3D world point and projected through the current camera,
 * so zooming, turning the camera and walking move it like anything else in the world.
 */
final class Particle
{
	// position and velocity on the sheet, in pixels at release (y down)
	float x;
	float y;
	float vx;
	float vy;
	float life;
	float maxLife;
	/** Size in pixels at release. */
	float size;
	float scale;
	float seed;
	float gravity;

	/** null for a spark. */
	EmberDesign design;

	// fireflies: wander heading
	float rot;
	// wisps: sway speed; fireflies: blink speed
	float freq;

	// drips: sheet y of the ground (NaN if unknown), and whether it has splashed
	float groundY = Float.NaN;
	boolean landed;

	// wisps: recent sheet positions {x0, y0, x1, y1, ...}, newest first
	float[] hist;
	int histCount;
	float histTimer;

	// the sheet in the world: where it starts (game coordinates; z grows downwards),
	// its sideways direction, and how many pixels one game unit was at release
	float originX;
	float originY;
	float originZ;
	float rightX;
	float rightY;
	float pixelsPerUnit;

	// projected for this frame: screen position, tail (where it was a moment ago),
	// size on screen and the wisp history on screen
	boolean visible;
	float sx;
	float sy;
	float tx;
	float ty;
	float ds;
	float[] histS;
}
