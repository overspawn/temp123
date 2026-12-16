# Casino map: where the games are

The casino map (the sandstone palace on an island, from the owners' `.schematic`) with every BlockBet station
placed. Coordinates are for the map pasted with its corner at 0,0,0, which is how the delivered world is set up.

## Layout (version 4)

| Where | Stations |
|---|---|
| Atrium, ground floor (players stand at y 44) | roulette-1 and roulette-3 (rings at x 307 / 275, z 174-190, entrances facing the doors to the south, 20 seats round each) and nothing else, so the view from the entrance is clear |
| Front fountain | monument-1: the BlockBet chip (gold, quartz edge, bold black B on both faces) where the prismarine globe was, 286-297 / 46-58 / 271-272. Place with /bbstation placeat monument monument-1 292 46 272 north |
| West wing (stand y 45) | plinko-1 (z 171), blackjack-1 (z 180), blackjack-2 (z 196), plinko-2 (z 205); screens face the hall |
| East wing (stand y 45) | crash-1 (z 171), blackjack-3 (z 180), blackjack-4 (z 196), crash-2 (z 205) |
| Corner rooms | coinflip-1 (NW), coinflip-2 (NE), coinflip-3 (SW), coinflip-4 (SE) |
| Halls | blackjack-5 (north hall, by the stairs), blackjack-6 and blackjack-7 (south hall) |
| Top room (floor y 60, stand y 61) | mines-1..5 along the north side, mines-6..10 along the south side, jackpot-1 and limbo-1 at the west end, slots-1 and dice-1 at the east end |
| Outside, by spawn | leaderboard-1 and leaderboard-2 on either side of the path |
| Race track (west of the casino) | horses-1 betting booth on the east walkway (stand at 230 42 165 facing east); the horses run the track's 5 lanes (x 213.5-225.5, z 153.5 to 199.5) |

These replace the original builder's 20 non-working card tables (8 in the wings, 4 big ones in the corner rooms,
6 in the halls, the checkered table and the wooden card table in the south hall). Only the tables, their chairs,
cards and lamps were removed (757 blocks); walls, rugs, bar tables, pillars and decoration are untouched. Two
small hall corners (near x 318, z 161 and z 215) had no room for a station and were left empty for decorating.

**Top room.** The room around the atrium opening was sealed in the original map. It now has four doorways
(3 wide, two stair steps up from the corridor): north wall x 288-290 (where the staircase comes up), south wall
x 288-290, west wall z 187-189, east wall z 187-189.

**Getting upstairs.** 15 sandstone steps in the north hall, going east from x 272 to x 286 (z 164-166).

**Spawn** is at 292 41 238 on the path in front of the steps, facing the doors. The plugin sends players there
when they join, and anyone who falls off the island goes back there. World rules saved in the world: no mobs,
no mob griefing, clear weather, time fixed at 12500 (sunset), respawn radius 0, peaceful.

Every station is reachable on foot from spawn (checked with a walk test over the whole building).

## Rebuilding it on another server

Stand at each spot with the given yaw (0 south, 90 west, 180 north, -90 east) and run the command:

```
/tp @s 257.5 45 171.5 90 0    then  /bbstation place plinko plinko-1
/tp @s 257.5 45 205.5 90 0    then  /bbstation place plinko plinko-2
/tp @s 326.5 45 171.5 -90 0    then  /bbstation place crash crash-1
/tp @s 326.5 45 205.5 -90 0    then  /bbstation place crash crash-2
/tp @s 258.5 45 180.5 90 0    then  /bbstation place blackjack blackjack-1
/tp @s 258.5 45 196.5 90 0    then  /bbstation place blackjack blackjack-2
/tp @s 326.5 45 180.5 -90 0    then  /bbstation place blackjack blackjack-3
/tp @s 326.5 45 196.5 -90 0    then  /bbstation place blackjack blackjack-4
/tp @s 254.5 45 166.5 180 0    then  /bbstation place coinflip coinflip-1
/tp @s 329.5 45 166.5 180 0    then  /bbstation place coinflip coinflip-2
/tp @s 254.5 45 210.5 0 0    then  /bbstation place coinflip coinflip-3
/tp @s 329.5 45 210.5 0 0    then  /bbstation place coinflip coinflip-4
/tp @s 272.5 44 168.5 90 0    then  /bbstation place blackjack blackjack-5
/tp @s 272.5 44 202.5 0 0    then  /bbstation place blackjack blackjack-6
/tp @s 283.5 44 208.5 0 0    then  /bbstation place blackjack blackjack-7
/tp @s 284.5 41 240.5 90 0    then  /bbstation place leaderboard leaderboard-1
/tp @s 300.5 41 240.5 -90 0    then  /bbstation place leaderboard leaderboard-2
/tp @s 277.5 61 177.5 180 0    then  /bbstation place mines mines-1
/tp @s 286.5 61 177.5 180 0    then  /bbstation place mines mines-2
/tp @s 295.5 61 177.5 180 0    then  /bbstation place mines mines-3
/tp @s 304.5 61 177.5 180 0    then  /bbstation place mines mines-4
/tp @s 313.5 61 177.5 180 0    then  /bbstation place mines mines-5
/tp @s 277.5 61 199.5 0 0    then  /bbstation place mines mines-6
/tp @s 286.5 61 199.5 0 0    then  /bbstation place mines mines-7
/tp @s 295.5 61 199.5 0 0    then  /bbstation place mines mines-8
/tp @s 304.5 61 199.5 0 0    then  /bbstation place mines mines-9
/tp @s 313.5 61 199.5 0 0    then  /bbstation place mines mines-10
/tp @s 271.5 61 179.5 90 0    then  /bbstation place jackpot jackpot-1
/tp @s 317.5 61 178.5 -90 0    then  /bbstation place slots slots-1
/tp @s 317.5 61 196.5 -90 0    then  /bbstation place dice dice-1
/tp @s 265.5 61 196.5 90 0    then  /bbstation place limbo limbo-1
/tp @s 230.5 42 165.5 -90 0    then  /bbstation place horses horses-1
/tp @s 307.5 44 172.5 0 0    then  /bbstation row roulette 3
```

Clear the atrium first (see git history of this file for the clear and staircase commands), remove the card
tables, and cut the top-room doorways.

## Converting the schematic

The file is the old MCEdit `.schematic` format (1.12 block ids). WorldEdit 7.4.7 on Paper 26.4 converts it on load:
`//schem load <name>.schematic mcedit`, then `//paste -a` while standing at 292 41 243 to put its corner at 0,0,0.
1,372 leaf blocks in the file are not marked as placed by a player and slowly decay; in the delivered world they
are all restored and persistent. The schematic's signs are blank, so the "Failed to parse" lines while pasting
lose nothing.

## Installing the delivered world

Get `blockbet-casino-map-v4.zip`. Stop Minecraft, replace `/opt/mc/casino` with its `casino` folder, copy its
`plugins/BlockBet/stations.yml` into `/opt/mc/plugins/BlockBet/`, `chown -R blockbet:blockbet` both, start.
The screens' maps live inside the world (`casino/data/minecraft/maps`) and their ids are in `stations.yml`, so
copy both together. `server.properties` needs `level-name=casino` and the void flat generator settings.

## Look and seats (layout v5)

Every station is built from blocks that exist in Minecraft 1.8 (quartz, polished andesite/diorite, black stained clay,
wool, gold, sea lanterns), so 1.8 clients see the same thing as new ones. Games have quartz slab chairs in front
(blackjack 3, coinflip 2, crash 2, the rest 1, roulette 20 round the wheel): right-click to sit, sneak to stand.
Chairs are only placed on empty air, never over the map's own blocks. After an update that changes the builds,
run `/bbstation rebuild all`.

## White-and-gold restyle (optional, one command)

`/bbstation restyle preview` lists what would change; `/bbstation restyle apply` swaps the casino building's blocks
(x 236-348, z 146-230): sandstone and end stone to quartz (chiseled sandstone to gold), birch, spruce and jungle wood to dark oak,
diorite to polished diorite, the pillars' brown mushroom caps to gold and coarse dirt bands to dark oak, iron trapdoor ledges to quartz slabs (the grilles in front of the ceiling lamps stay), rough stone
inside the walls to polished andesite, and red carpet down the open aisles of the ground floor's main hall. Stations,
the roof's own blocks and the land around are left alone. Every change is saved in `plugins/BlockBet/restyle-backup.txt`;
`/bbstation restyle undo` puts the old blocks back (except any that were changed again since).
Running apply again after a plugin update only adds the new swaps; undo reverts every apply, newest first.

## Map repair (lamps, doors, trapdoors)

`/bbstation fixmap` repairs what pasting the map broke, from lists taken from the original map file:
the 5,500 ceiling redstone lamps (lit in the original, switched off by the paste; `lamps.txt`), the doors (about 950
decorative half-doors that modern Minecraft deletes on the next block update, and the rest scrambled; `doors.txt`), and
the trapdoors below. The plugin keeps those lamps lit and those doors standing: block updates next to them are ignored.
Doors are only put back where their surroundings still match the original (not in areas cleared for the games).

## Trapdoor repair

Pasting the map flipped 605 wooden trapdoors (mostly ones that should stand open as panels and railings).
`/bbstation fixtrapdoors` sets each back to its state in the original map, from `plugin/src/main/resources/trapdoors.txt`.
It only touches a trapdoor that is still there and isn't part of a station, and it is safe to run again.
