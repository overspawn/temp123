# Casino map: where the games are

The casino map (the sandstone palace on an island, from the owners' `.schematic`) with every BlockBet station
placed. Coordinates are for the map pasted with its corner at 0,0,0, which is how the delivered world is set up.
If you paste the schematic somewhere else, add your offset to every coordinate below.

## Layout

**Ground floor, central atrium** (floor at y 43, players stand at y 44)

| Station | Where | Faces |
|---|---|---|
| roulette-1, -2, -3 | rings centred at x 307 / 291 / 275, z 182 | entrances open onto the north corridor (z 173) |
| plinko-1 | x 275-293, z 192-198, in the tall open part of the atrium | front faces the south hall |
| crash-1 | x 297-303, z 194-196, in the tall open part | front faces the south hall |

The atrium's pillars and the central bar counter were removed to make room (x 268-315, z 174-202), and its floor
was redone in polished andesite with a sandstone border and a smooth sandstone walkway (z 190-191). The invisible
barrier layer at y 59 over the open part was kept: it is the "glass" floor people upstairs walk on.

**Upper floor** (floor at y 58, players stand at y 59)

| Station | Where |
|---|---|
| mines-1 to mines-5 | west corridor, boards on the west wall, z 207 / 199 / 191 / 183 / 175 |
| mines-6 to mines-10 | east corridor, boards on the east wall, z 169 / 177 / 185 / 193 / 201 |
| jackpot-1 | west corridor, north end (x 249-255, z 159-165) |
| coinflip-1 | east corridor, south end (x 331-334, z 207-217) |

The ground-floor side wings were left as they are (the lobby).

**Getting upstairs.** The original map had no way from the ground floor to the upper floor, so a staircase was
added in the north hall: 15 sandstone steps going east from x 272 to x 286 (z 164-166, y 44 up to y 58), with
sandstone walls as a railing around the top opening (x 281-286). The top step comes out at x 287 on the upper floor.

**Spawn** is at 292 41 238, on the road in front of the entrance steps, facing the doors (`/setworldspawn 292 41 238 180 0`).
Every station can be walked to from there.

## Rebuilding it on another server

Stand at each spot, facing the given way, and run the command (yaw: 0 south, 90 west, 180 north, -90 east):

```
/tp @s 307.5 44 172.5 0 0      then  /bbstation row roulette 3
/tp @s 284.5 44 200.5 180 0    then  /bbstation place plinko plinko-1
/tp @s 300.5 44 199.5 180 0    then  /bbstation place crash crash-1
/tp @s 254.5 59 207.5 90 0     then  /bbstation row mines 5
/tp @s 329.5 59 169.5 -90 0    then  /bbstation row mines 5
/tp @s 258.5 59 162.5 90 0     then  /bbstation place jackpot jackpot-1
/tp @s 329.5 59 212.5 -90 0    then  /bbstation place coinflip coinflip-1
```

Before placing, clear the atrium. A station only checks that it does not overlap another station, so it will
build straight into any map blocks in the way:

```
/fill 268 44 174 315 56 202 air
/fill 285 44 183 298 58 192 air
/fill 268 43 174 315 43 202 polished_andesite
/fill 268 43 174 315 43 174 cut_sandstone
/fill 268 43 202 315 43 202 cut_sandstone
/fill 268 43 174 268 43 202 cut_sandstone
/fill 315 43 174 315 43 202 cut_sandstone
/fill 269 43 190 314 43 191 smooth_sandstone
```

The staircase, step by step (i = 0 to 14): `/setblock (272+i) (44+i) z sandstone_stairs[facing=east]` for z 164, 165
and 166, `cut_sandstone` under each step down to y 44, and air above each step up to y 58 (to y 60 for the last
step) so there is headroom where it passes through the upper floor. Then put `sandstone_wall` at y 59 along
z 163 and z 167 (x 282-286) and along x 281 (z 163-167).

Placing the stations replaces only floor tiles under them (the ring floors at y 43, and floor blocks under the
mines bases at y 58). No walls or other structure is touched.

## Converting the schematic

The file is the old MCEdit `.schematic` format (1.12 block ids). WorldEdit 7.4.7 on Paper 26.4 converts it on load:
`//schem load <name>.schematic mcedit`, then `//paste -a` while standing at 292 41 243 to put its corner at 0,0,0.
1,372 leaf blocks in the file are not marked "placed by player", so they slowly decay once pasted. In the
delivered world every one of them has been put back and made persistent. To fix a fresh paste, set each one to
`<type>_leaves[persistent=true]` (oak, spruce, birch, jungle, acacia or dark oak). A whole-map `//replace` works
too, but it is slow at this size. Force-load the chunks first (`/forceload add`), because console commands do
nothing in chunks that are not loaded. The schematic's signs are blank, so the "Failed to parse" lines
in the log while pasting lose nothing.

## Installing the delivered world

The world is not stored in git because it is too large. Get it from the `blockbet-casino-map.zip` sent with this
change. Copy its `casino` folder next to `paper.jar`, and its `plugins/BlockBet/stations.yml` into
`plugins/BlockBet/`. Then set these in `server.properties` so that chunks outside the island stay empty void:

```
level-name=casino
level-type=minecraft\:flat
generator-settings={"layers"\:[{"block"\:"minecraft\:air","height"\:1}],"biome"\:"minecraft\:plains"}
```
