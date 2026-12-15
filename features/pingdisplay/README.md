# Ping Display

The connection's latency on the HUD, in milliseconds, as the game's tab list counts it: the
time since the last keepalive round trip to the server answered.

Nothing draws until the server has answered one: singleplayer, and the moments before a
server's first keepalive, have nothing to measure. What's shown is the last answer, or, with
**Show average** on, that answer next to a rolling average over the last five seconds.

Colors by latency when asked: green to 80 ms, amber to 200 ms, red past that.
