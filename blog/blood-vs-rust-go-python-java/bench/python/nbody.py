"""Five-body solar system simulation, symplectic Euler, one object per body."""
import sys
from itertools import combinations
from math import pi, sqrt

SOLAR_MASS = 4 * pi * pi
DAYS = 365.24


class Body:
    __slots__ = ("x", "y", "z", "vx", "vy", "vz", "mass")

    def __init__(self, x, y, z, vx, vy, vz, mass):
        self.x, self.y, self.z = x, y, z
        self.vx, self.vy, self.vz = vx * DAYS, vy * DAYS, vz * DAYS
        self.mass = mass * SOLAR_MASS


BODIES = [
    Body(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0),
    Body(4.84143144246472090e+00, -1.16032004402742839e+00, -1.03622044471123109e-01, 1.66007664274403694e-03, 7.69901118419740425e-03, -6.90460016972063023e-05, 9.54791938424326609e-04),
    Body(8.34336671824457987e+00, 4.12479856412430479e+00, -4.03523417114321381e-01, -2.76742510726862411e-03, 4.99852801234917238e-03, 2.30417297573763929e-05, 2.85885980666130812e-04),
    Body(1.28943695621391310e+01, -1.51111514016986312e+01, -2.23307578892655734e-01, 2.96460137564761618e-03, 2.37847173959480950e-03, -2.96589568540237556e-05, 4.36624404335156298e-05),
    Body(1.53796971148509165e+01, -2.59193146099879641e+01, 1.79258772950371181e-01, 2.68067772490389322e-03, 1.62824170038242295e-03, -9.51592254519715870e-05, 5.15138902046611451e-05),
]
PAIRS = list(combinations(BODIES, 2))


def offset_momentum():
    sun = BODIES[0]
    px = sum(b.vx * b.mass for b in BODIES)
    py = sum(b.vy * b.mass for b in BODIES)
    pz = sum(b.vz * b.mass for b in BODIES)
    sun.vx, sun.vy, sun.vz = -px / SOLAR_MASS, -py / SOLAR_MASS, -pz / SOLAR_MASS


def energy():
    e = sum(0.5 * b.mass * (b.vx * b.vx + b.vy * b.vy + b.vz * b.vz) for b in BODIES)
    for p, q in PAIRS:
        dx, dy, dz = p.x - q.x, p.y - q.y, p.z - q.z
        e -= p.mass * q.mass / sqrt(dx * dx + dy * dy + dz * dz)
    return e


def advance(steps, dt):
    bodies, pairs = BODIES, PAIRS
    for _ in range(steps):
        for p, q in pairs:
            dx = p.x - q.x
            dy = p.y - q.y
            dz = p.z - q.z
            d2 = dx * dx + dy * dy + dz * dz
            mag = dt / (d2 * sqrt(d2))
            mi = p.mass * mag
            mj = q.mass * mag
            p.vx -= dx * mj
            p.vy -= dy * mj
            p.vz -= dz * mj
            q.vx += dx * mi
            q.vy += dy * mi
            q.vz += dz * mi
        for b in bodies:
            b.x += dt * b.vx
            b.y += dt * b.vy
            b.z += dt * b.vz


def main():
    offset_momentum()
    print(f"{energy():.9f}")
    advance(int(sys.argv[1]), 0.01)
    print(f"{energy():.9f}")


if __name__ == "__main__":
    main()
