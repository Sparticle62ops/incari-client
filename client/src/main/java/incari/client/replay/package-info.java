/**
 * Replays (ADR 0078): the game's side of the Replay module. Recording taps the packets the client
 * decodes ({@code ReplayTap}, one hook in {@code PacketDecoder}) into a file; watching plays a file
 * into a connection of its own ({@code ReplayLink}) as if a server sent it, the player a spectator.
 */
@NullMarked
package incari.client.replay;

import org.jspecify.annotations.NullMarked;
