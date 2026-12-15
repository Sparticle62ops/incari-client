# Damage Indicator

A small arrow around the middle of the screen pointing where the last hit came from, gone again
after a couple of seconds. It turns with the player: the arrow keeps pointing at where the
attacker stood.

It follows the game's own hurt flash and the attacker the game remembers (the one a mob was
aiming at, or the entity the damage event named). A hit the game doesn't name an attacker for
draws nothing, rather than pointing the wrong way: on some servers a player's hit arrives with
no remembered attacker, and the arrow waits for one it knows.

Held hits aren't counted again: while the flash is still on, a new arrow only starts when the
attacker moves to a different direction, or a fresh flash begins after this one ended.
