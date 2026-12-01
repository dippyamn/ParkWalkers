# Park Walkers (Paper plugin)

Ambient NPC crowds for theme-park maps. Pure Paper API: no Fabric, no NMS, no packet library, no other plugins needed.

Each walking group is just numbers (an invisible "anchor" on your node graph) until a player comes within view
distance. Only then do its people become real entities: AI off, invulnerable, silent, non-collidable, non-persistent,
and visible ONLY to the players who are in range (`Entity#setVisibleByDefault(false)` + `Player#showEntity`). When the
last viewer leaves, the entities are removed again. Nothing is ever saved into your world.

## Install
Drop `ParkWalkers-0.2.0.jar` into `plugins/` and restart. Needs Paper 1.21+ (Java 21+). Op-only (`parkwalkers.admin`).
Config and graph live in `plugins/ParkWalkers/` (`config.json`, `graph.json`).

Default person is a Mannequin (Paper 1.21.9+), with optional skins from `skins` in the config. On older servers an
unknown entity type falls back to Villager.

## Building
Option A, on your PC: install JDK 21 and Gradle 8.x, then `gradle build`. The jar is in `build/libs/`.
Option B, no Java needed: push this folder to a GitHub repo. The included workflow (`.github/workflows/build.yml`)
builds it; download the jar from the Actions tab.
To target a newer Paper API, edit `paper_api_version` in `gradle.properties`.

## Authoring walkways (op only)
Stand where the path should go:

    /parkwalk node add            (auto-named; links to the previous node you added)
    /parkwalk node add gate       (named)
    /parkwalk node add loop detached
    /parkwalk node anchor gate    (continue chaining from an existing node -> branches)
    /parkwalk link a b / unlink a b
    /parkwalk node stop <name> <minSec> <maxSec>   (benches, ride queues, photo spots)
    /parkwalk node weight <name> <w>               (popular spots attract more groups)
    /parkwalk node remove <name>

Straight lines are walked between nodes, so put nodes at corners and at stair/ramp ends.

### Editing what you built
    /parkwalk node move <name>              (to where you stand; keeps all links)
    /parkwalk node move <name> <x> <y> <z>  (exact coordinates, no ~)
    /parkwalk node rename <old> <new>       (links and your chain anchor follow)
    /parkwalk node insert <a> <b> [name]    (new node where you stand, re-routes the a-b link through it)
    /parkwalk node split <a> <b> [name]     (same, but at the midpoint of a-b)
    /parkwalk node info <name>              (position, radius, stop, links with lengths)
    /parkwalk undo [n]   /parkwalk redo [n]   /parkwalk history

Undo covers every graph edit (add/remove/move/rename/insert/link/unlink/stop/weight/radius) and population
changes (`spawn`, `clear`). One shared stack for all admins, last 100 edits, kept in memory only (cleared by
`/parkwalk reload` and server restart). Walking groups are kept in place across edits where possible: moving a
node slides the people on its edges with it instead of resetting them.

### Seeing what you built
    /parkwalk show [on|off]      draw the graph with particles (only to you, only near you)
    /parkwalk debug [on|off]     draw what the simulation is doing
    /parkwalk debug stuck        list the worst places people get stuck, with the nearest node
    /parkwalk debug clear        forget the recorded stuck spots

`show`: blue flame = node, orange flame on top = stop, green ring = radius, white dots = links, tall white
column = the node your next `node add` will chain from. The action bar shows the nearest node's radius, weight,
stop time and link count, and warns `(NOT LINKED)` for orphans.

`debug`: yellow column = a group's anchor (two dots ahead of it show its heading), blue sparks = each person's
current goal (plus a short line to it when you are close), red cloud over a head = stuck, red columns on the
ground = recorded stuck hot spots. The action bar shows group/people/stuck counts and, for the person nearest
you, their role, what they are doing (following, orbiting, wandering a stop, backing away, "goal in wall"...),
distance to goal, speed and stuck time. Only groups a player can currently see have per-person state.

Tuning (config.json): `vizRange` (40), `vizIntervalTicks` (10), `vizMaxParticles` (700 per redraw per admin).
Both views are per-admin toggles and reset on server restart.

## Crowd
    /parkwalk spawn <groups> <minSize> <maxSize>   (e.g. 150 1 5 -> 150 groups of 1-5 people)
    /parkwalk clear     /parkwalk status     /parkwalk reload

Config: `plugins/ParkWalkers/config.json` (view distance, speed, skins, entity types, per-player cap).
Graph:  `plugins/ParkWalkers/graph.json`.

## How people move
Each group has an invisible "anchor" that walks your node graph (cheap math, always running).
Only while a player is within view distance do the individual people exist and steer on their own:

- **Paths are corridors, stops are areas.** `/parkwalk node radius <name> <r>` sets the half-width of the walkable
  area at a node (default 2). People pick their own lane within it, and at a stop they amble to random spots in the
  radius, linger, look at each other, and move on. Big radius on a plaza = people explore it.
- **They avoid terrain:** solid blocks, fences/walls, ledges, water, low ceilings, unloaded chunks. Kerbs and
  stairs (<=1 block steps) are fine. Turn off with `blockAvoidance: false`.
- **They avoid each other and real players** (`separationRadius`, `playerAvoidRadius`).
- **Different paces:** `slowFraction` dawdle behind (the group slows down to wait), `fastFraction` stride ahead or
  loop around the group like kids (`orbitFraction`). `leashRadius` is how far anyone strays.
- If someone gets stuck (dead end / U-shaped obstacle) for ~4 s they rejoin the group.

Group-level routing is your hand-placed graph; there is no per-person A*. Place nodes so each straight segment is
walkable, and the people handle the rest locally.

## Reacting to real players
- Everyone steps around you. While you **sprint, jump, fly, or move very fast** you count as "loud" for ~1.5 s:
  personal space grows (`playerLoudAvoidRadius`) and people nearby get **startled** - they freeze for a beat, face
  you, then back away (`startleRadius`, `startleSeconds`, `startleSpeed`). Each person has their own skittishness,
  so some flinch from far away and some barely react. Walking or sneaking up calmly doesn't spook anyone.
- Idle people sometimes turn to look at you (`curiosityRadius`, `curiosityChance`).
- Nobody is teleported back to their group while a player is within `unstickMinPlayerDistance`; they keep trying to
  walk around instead.
- Disable startle with `startleEnabled: false`; set `curiosityRadius`/`playerAvoidRadius` to 0 to disable those.

## Performance notes (real entities vs. packets)
Because the people are real entities while viewed, they cost a little server time (entity tick + a teleport about
10 times a second per moving person), but only for groups a player can currently see, and `maxVisibleNpcsPerPlayer`
(default 200) caps it. If you run many players in one busy area, lower `viewDistance` and `maxVisibleNpcsPerPlayer`.
Clients only see entities inside Paper's entity tracking range (spigot/paper config); if you raise `viewDistance`
above it, raise the tracking range too.
Other plugins can see these entities (e.g. `/kill @e`, entity counters). A killed person is respawned automatically.
Particle views are limited to about 32 blocks by the client, hence `vizRange` defaults to 32.
