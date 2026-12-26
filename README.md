# AncientShips (Paper 26.4) - first build, untested

## Use
/ships                 recipes (also in the normal recipe book)
/ships give <id>       admin: get a ship without crafting
Right-click water with a ship item to launch it (large ships need open sea).
Right-click a seat or the side of the hull to sit. Only the helm steers: W A S D.
F5 camera distance scales with hull size while aboard. Camera and server chunk view distances reset on dismount; chunk visibility is still limited by the player's client render distance.
Sneak + right-click: cargo (owner). Left-click an empty ship to pack it up (owner/admin); ships with cargo must be emptied first.
Resource pack: plugins/AncientShips/AncientShips_resource_pack.zip

Ship ids: egyptian_reed_boat viking_longship greek_trireme roman_corbita
celtic_veneti_ship phoenician_cargo_ship

## Add a ship
Make plugins/AncientShips/ships/<lowercase_id>/ containing:
  model.json   Blockbench "Java Block/Item" export (one texture)
  texture.png
  ship.yml     copy one from another ship and edit it
Then run /ships reload and send players the new pack.

## First things to check
- Ship faces backwards: change model-yaw-offset (180 or 0) in ship.yml.
- Seats too high or low: edit the middle number of each seat.
- Ships collide with each other and shorelines. Invisible temporary deck collision appears while a ship is stopped and is restored when it moves; step off the deck before sailing. Masts pass through bridges.
