package incari.app.desktop.smoke;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;
import org.lwjgl.sdl.SDLVideo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Agent-control input seam for the desktop client: the listener a trusted local agent drives the
 * game through, with {@link SdlInjector} putting every input on SDL's queue, the same path a
 * player's input takes.
 *
 * <p>Off unless the launcher passes {@code -Dincari.agentctl=<port>} (never in a build players
 * get). Binds 127.0.0.1 only, one client at a time, and requires token auth before anything else:
 * a 128-bit hex token, like agentctl's, read from {@code -Dincari.agentctl.token=<path>} (default
 * {@code <gameDir>/agentctl.token}, created 0600 when missing). The line protocol is agentctl's:
 * one {@code auth <token>} line, then one JSON command line in, one JSON reply line out.
 *
 * <p>Commands, all through the injector: {@code key} (named key or raw scancode/keycode, down, up
 * or tap), {@code mouse} (down, up or click), {@code mousemove} (absolute fractions or relative
 * counts), {@code turn} (degrees, as pixel counts times {@code scale}), {@code type} (SDL text
 * input), {@code shot} (PNG to a path), {@code snapshot} (the frame as base64 PNG in the reply),
 * {@code watch} (periodic snapshots to a folder), {@code state} (menu, screen or world, and the
 * frame rate this listener counts), {@code release} (everything held up), {@code panic} (release
 * and log), {@code ping}.
 *
 * <p>Every key and button this listener holds is released when the client disconnects, on any
 * error in the session, and on {@code panic}: a dropped socket never leaves the player walking.
 */
public final class AgentCtlServer {

    private static final Logger LOGGER = LoggerFactory.getLogger("Agent control");

    private final Minecraft minecraft;
    private volatile @Nullable SdlInjector input;
    /** The keys and mouse buttons currently held down, released on disconnect, error or panic. */
    private final Set<HeldKey> heldKeys = new HashSet<>();
    private final Set<Integer> heldButtons = new HashSet<>();
    private @Nullable Thread watcher;

    /** One key the listener holds: its SDL scancode and, when it has one, its keycode. */
    private record HeldKey(int scancode, int keycode) {}

    private AgentCtlServer(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    /** Listens on the port {@code incari.agentctl} names, if it's set, on a thread of its own. */
    public static void startIfRequested(Path gameDirectory) {
        String port = System.getProperty("incari.agentctl");
        if (port == null || port.isBlank()) {
            return;
        }
        String tokenProperty = System.getProperty("incari.agentctl.token", "");
        Path tokenFile = tokenProperty.isBlank()
                ? gameDirectory.resolve("agentctl.token")
                : Path.of(tokenProperty);
        Thread.ofPlatform().name("Incari agent control").daemon().start(() -> {
            try (ServerSocket server = agentCtlSocket(Integer.parseInt(port))) {
                LOGGER.info("Agent control on 127.0.0.1:{} (token {})", port, tokenFile);
                Minecraft minecraft = waitForGame();
                AgentCtlServer agent = new AgentCtlServer(minecraft);
                try {
                } catch (RuntimeException e) {
                    LOGGER.warn("The frame counter couldn't prime; commands still serve", e);
                }
                while (true) {
                    try (Socket socket = server.accept()) {
                        agent.serve(socket, tokenFile);
                    } catch (Exception e) {
                        LOGGER.warn("An agent-control session ended in an error", e);
                    }
                }
            } catch (IOException e) {
                LOGGER.error("The agent control server stopped", e);
            }
        });
    }

    /** Binds the loopback control port, retrying while a previous game instance releases it. */
    private static ServerSocket agentCtlSocket(int port) throws IOException {
        ServerSocket server = new ServerSocket();
        server.setReuseAddress(true);
        IOException last = new IOException("agent control port " + port + " never freed");
        for (int attempt = 0; attempt < 60; attempt++) {
            try {
                server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1);
                return server;
            } catch (IOException e) {
                last = e;
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted waiting for the agent control port", ie);
                }
            }
        }
        throw last;
    }

    private void serve(Socket socket, Path tokenFile) throws IOException {
        String token = readToken(tokenFile);
        socket.setSoTimeout(0);
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
        try {
            String auth = in.readLine();
            String given = auth == null ? "" : auth.strip();
            boolean authed = given.startsWith("auth ") && sameToken(given.substring(5).strip(), token);
            if (!authed) {
                out.println(error("bad or missing auth token"));
                return;
            }
            out.println(reply(Map.of("authed", true)));
            String line;
            while ((line = in.readLine()) != null) {
                String answer;
                try {
                    answer = run(line.strip());
                } catch (RuntimeException | IOException e) {
                    answer = error(e.toString().replace('\n', ' '));
                    releaseAll();
                    LOGGER.warn("An agent-control command failed; released everything held", e);
                }
                out.println(answer);
            }
        } finally {
            releaseAll();
            stopWatch();
        }
    }

    private String run(String line) throws IOException {
        Map<String, Object> command = Json.parse(line);
        String name = Json.str(command, "cmd");
        if (name == null) {
            throw new IllegalArgumentException("Every command needs a cmd field");
        }
        SdlInjector injector = injector();
        if (injector == null) {
            throw new IllegalStateException("The client window is not ready yet");
        }
        return switch (name) {
            case "ping" -> reply(Map.of());
            case "state" -> {
                Map<String, Object> live = onGameThread(() -> {
                    var current = minecraft.gui.screen();
                    boolean inWorld = minecraft.level != null && minecraft.player != null;
                    String kind = current == null ? (inWorld ? "world" : "menu") : "screen";
                    return Map.<String, Object>of(
                            "state",
                            kind,
                            "screen",
                            current == null ? "" : current.getClass().getSimpleName(),
                            "fps",
                            framesPerSecond());
                });
                yield reply(live);
            }
            case "player" -> {
                Map<String, Object> live = onGameThread(() -> {
                    if (minecraft.level == null || minecraft.player == null) {
                        return Map.<String, Object>of("inWorld", false);
                    }
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("inWorld", true);
                    out.put("x", r2(minecraft.player.getX()));
                    out.put("y", r2(minecraft.player.getY()));
                    out.put("z", r2(minecraft.player.getZ()));
                    out.put("yaw", Math.round(minecraft.player.getYRot()));
                    out.put("pitch", r2(minecraft.player.getXRot()));
                    out.put("hp", r2(minecraft.player.getHealth()));
                    out.put("food", minecraft.player.getFoodData().getFoodLevel());
                    out.put("sel", minecraft.player.getInventory().getSelectedItem().toString());
                    var inventory = minecraft.player.getInventory();
                    int slotIdx = -1;
                    StringBuilder slotErr = new StringBuilder();
                    for (String method : List.of("getSelectedSlot", "getSelectedSlotIndex", "getSelectedHotbarSlot")) {
                        try {
                            slotIdx = (Integer) inventory.getClass().getMethod(method).invoke(inventory);
                            slotErr.setLength(0);
                            break;
                        } catch (NoSuchMethodException e) {
                            slotErr.append("no method ").append(method).append("; ");
                        } catch (Exception e) {
                            slotErr.append(method).append(": ").append(e).append("; ");
                        }
                    }
                    if (slotIdx < 0) {
                        for (String field : List.of("selectedSlot", "selected", "selectedHotbarSlot")) {
                            try {
                                slotIdx = net.minecraft.world.entity.player.Inventory.class.getField(field).getInt(inventory);
                                slotErr.setLength(0);
                                break;
                            } catch (NoSuchFieldException e) {
                                slotErr.append("no field ").append(field).append("; ");
                            } catch (Exception e) {
                                slotErr.append(field).append(": ").append(e).append("; ");
                            }
                        }
                    }
                    out.put("slot", slotIdx);
                    if (slotIdx < 0) {
                        StringBuilder names = new StringBuilder();
                        for (var declared : net.minecraft.world.entity.player.Inventory.class.getDeclaredFields()) {
                            if (names.length() > 0) {
                                names.append(',');
                            }
                            names.append(declared.getName());
                        }
                        out.put("slot_error", slotErr.toString());
                        out.put("slot_fields", names.toString());
                    }
                    out.put("grab", minecraft.mouseHandler.isMouseGrabbed());
                    var screen = minecraft.gui.screen();
                    out.put("screen", screen == null ? "" : screen.getClass().getSimpleName());
                    if (screen != null && "DisconnectedScreen".equals(screen.getClass().getSimpleName())) {
                        Map<String, Object> disc = new LinkedHashMap<>();
                        for (var declared : screen.getClass().getDeclaredFields()) {
                            try {
                                declared.setAccessible(true);
                                Object value = declared.get(screen);
                                String text = "";
                                if (value instanceof net.minecraft.network.chat.Component component) {
                                    text = component.getString();
                                } else if (value != null) {
                                    text = value.toString();
                                }
                                if (!text.isEmpty()) {
                                    disc.put(declared.getName(), text.length() > 400 ? text.substring(0, 400) : text);
                                }
                            } catch (Exception ignored) {
                                // unreadable field
                            }
                        }
                        out.put("disc", disc);
                    }
                    if (minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                        var pos = hit.getBlockPos();
                        out.put("block",
                                pos.getX() + "," + pos.getY() + "," + pos.getZ() + " "
                                        + blockName(minecraft.level.getBlockState(pos)));
                    } else {
                        out.put("block", "");
                    }
                    try {
                        out.put("dim", minecraft.level.dimension().toString());
                    } catch (Throwable e) {
                        out.put("dim", "err:" + e);
                    }
                    try {
                        StringBuilder tab = new StringBuilder();
                        var conn = minecraft.getConnection();
                        if (conn != null) {
                            for (Object info : conn.getOnlinePlayers()) {
                                if (tab.length() > 0) {
                                    tab.append(',');
                                }
                                try {
                                    tab.append(playerName(info));
                                } catch (Exception e) {
                                    tab.append(info);
                                }
                            }
                        }
                        out.put("tab", tab.toString());
                    } catch (Throwable e) {
                        out.put("tab", "err:" + e);
                    }
                    try {
                        out.put("chat", chatTail(minecraft.gui));
                    } catch (Throwable e) {
                        out.put("chat", "err:" + e);
                    }
                    out.put("fps", framesPerSecond());
                    out.put("ticks", minecraft.level.getGameTime());
                    double guiScale = -1;
                    try {
                        guiScale = (Double) minecraft.getWindow()
                                .getClass()
                                .getMethod("getGuiScale")
                                .invoke(minecraft.getWindow());
                    } catch (Exception ignore) {
                        // getGuiScale reflection only; guiScale stays -1
                    }
                    out.put("gui", guiScale);
                    out.put("winw", minecraft.getWindow().getWidth());
                    out.put("winh", minecraft.getWindow().getHeight());
                    StringBuilder items = new StringBuilder();
                    var inv = minecraft.player.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) {
                        var stack = inv.getItem(i);
                        if (!stack.isEmpty()) {
                            if (items.length() > 0) {
                                items.append(',');
                            }
                            items.append(stack.getItem()).append(':').append(stack.getCount());
                        }
                    }
                    out.put("items", items.toString());
                    StringBuilder hotbar = new StringBuilder();
                    for (int i = 0; i < 9; i++) {
                        if (hotbar.length() > 0) {
                            hotbar.append(',');
                        }
                        hotbar.append(i).append(':').append(inv.getItem(i).isEmpty() ? "" : inv.getItem(i).getItem());
                    }
                    out.put("hotbar", hotbar.toString());
                    try {
                        var vehicle = minecraft.player.getVehicle();
                        out.put("riding", vehicle != null);
                        if (vehicle != null) {
                            out.put("mount", entityName(vehicle));
                        }
                    } catch (Throwable e) {
                        out.put("riding", "err:" + e);
                    }
                    try {
                        // 26.4 reads the day clock through the clock manager (ModuleSky's route).
                        var level = minecraft.level;
                        long dayTime = level == null ? -1L
                                : level.dimensionType().defaultClock()
                                        .map(d -> level.clockManager().getInstance(d).totalTicks())
                                        .orElse(-1L);
                        out.put("time", dayTime);
                        out.put("daytime", dayTime < 0 ? -1L : Math.floorMod(dayTime, 24000L));
                    } catch (Throwable e) {
                        out.put("time", -1L);
                    }
                    return out;
                });
                yield reply(live);
            }
            case "ents" -> {
                Map<String, Object> live = onGameThread(() -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    List<Map<String, Object>> found = new ArrayList<>();
                    if (minecraft.level != null && minecraft.player != null) {
                        int limit = (int) Math.max(1, Math.min(60, Json.num(command, "limit", 40)));
                        double px = minecraft.player.getX();
                        double py = minecraft.player.getY();
                        double pz = minecraft.player.getZ();
                        for (var entity : minecraft.level.entitiesForRendering()) {
                            if (java.util.Objects.equals(entity, minecraft.player) || found.size() >= limit) {
                                continue;
                            }
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("id", entity.getId());
                            row.put("name", entityName(entity));
                            double dx = entity.getX() - px;
                            double dy = entity.getY() - py;
                            double dz = entity.getZ() - pz;
                            row.put("dx", r2(dx));
                            row.put("dy", r2(dy));
                            row.put("dz", r2(dz));
                            row.put("dist", r2(Math.sqrt(dx * dx + dy * dy + dz * dz)));
                            if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
                                row.put("hp", r2(living.getHealth()));
                            }
                            found.add(row);
                        }
                    }
                    out.put("ents", found);
                    return out;
                });
                yield reply(live);
            }
            case "blocks" -> {
                Map<String, Object> live = onGameThread(() -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    List<Map<String, Object>> found = new ArrayList<>();
                    if (minecraft.level != null && minecraft.player != null) {
                        int radius = (int) Math.max(1, Math.min(4, Json.num(command, "r", 3)));
                        int bx = (int) Math.floor(minecraft.player.getX());
                        int by = (int) Math.floor(minecraft.player.getY());
                        int bz = (int) Math.floor(minecraft.player.getZ());
                        for (int dy = -radius; dy <= radius; dy++) {
                            for (int ddx = -radius; ddx <= radius; ddx++) {
                                for (int ddz = -radius; ddz <= radius; ddz++) {
                                    var pos = new net.minecraft.core.BlockPos(bx + ddx, by + dy, bz + ddz);
                                    var state = minecraft.level.getBlockState(pos);
                                    if (state.isAir()) {
                                        continue;
                                    }
                                    Map<String, Object> row = new LinkedHashMap<>();
                                    row.put("x", bx + ddx);
                                    row.put("y", by + dy);
                                    row.put("z", bz + ddz);
                                    row.put("dx", ddx);
                                    row.put("dy", dy);
                                    row.put("dz", ddz);
                                    row.put("name", blockId(state));
                                    found.add(row);
                                }
                            }
                        }
                    }
                    out.put("blocks", found);
                    return out;
                });
                yield reply(live);
            }
            case "inv" -> {
                Map<String, Object> live = onGameThread(() -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    List<Map<String, Object>> slots = new ArrayList<>();
                    if (minecraft.player != null && minecraft.level != null) {
                        var inv = minecraft.player.getInventory();
                        for (int i = 0; i < inv.getContainerSize(); i++) {
                            var stack = inv.getItem(i);
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("slot", i);
                            row.put("where", i < 9 ? "hotbar" : i < 36 ? "main" : i < 40 ? "armor" : "offhand");
                            if (stack.isEmpty()) {
                                row.put("id", "");
                                row.put("count", 0);
                            } else {
                                row.put("id", itemId(stack));
                                row.put("count", stack.getCount());
                                if (stack.isDamageableItem()) {
                                    row.put("max", stack.getMaxDamage());
                                    row.put("dmg", stack.getDamageValue());
                                }
                            }
                            slots.add(row);
                        }
                    }
                    out.put("slots", slots);
                    return out;
                });
                yield reply(live);
            }
            case "ui" -> {
                Map<String, Object> live = onGameThread(() -> {
                    List<Map<String, Object>> out = new ArrayList<>();
                    String problem = "";
                    var screen = minecraft.gui.screen();
                    if (screen != null) {
                        problem = collectWidgetsSafe(screen, out, 0);
                    }
                    Map<String, Object> replyMap = new LinkedHashMap<>();
                    replyMap.put("screen", screen == null ? "" : screen.getClass().getSimpleName());
                    replyMap.put("widgets", out);
                    if (!problem.isEmpty()) {
                        replyMap.put("error", problem);
                    }
                    return replyMap;
                });
                yield reply(live);
            }
            case "clicktext" -> {
                String want = Json.str(command, "text", "");
                if (want.isBlank()) {
                    throw new IllegalArgumentException("clicktext needs a text field");
                }
                // windowSize() submits its own game-thread task, so it must run
                // BEFORE this one: nested, the inner get() waits on a game thread
                // that is already inside this lambda and never drains the queue.
                float[] win = windowSize();
                float[] click = onGameThread(() -> {
                    var screen = minecraft.gui.screen();
                    if (screen == null) {
                        return null;
                    }
                    int @Nullable [] center = findWidgetCenter(screen, want);
                    if (center == null) {
                        return null;
                    }
                    double scale = (double) win[0] / screen.width;
                    return new float[] {(float) (center[0] * scale), (float) (center[1] * scale)};
                });
                if (click == null) {
                    throw new IllegalArgumentException("No widget matching " + want + " on the current screen");
                }
                injector.moveTo(click[0], click[1]);
                sleep(150);
                injector.mouseButton(1, true);
                sleep(120);
                injector.mouseButton(1, false);
                yield reply(Map.of("clicked", want, "x", Math.round(click[0]), "y", Math.round(click[1])));
            }
            case "open" -> {
                String which = Json.str(command, "screen");
                Map<String, Object> live = onGameThread(() -> {
                    switch (which == null ? "" : which) {
                        case "title" -> minecraft.gui.setScreen(new TitleScreen());
                        case "multiplayer" -> minecraft.gui.setScreen(new JoinMultiplayerScreen(new TitleScreen()));
                        case "direct-connect" -> minecraft.gui
                                .setScreen(new DirectJoinServerScreen(new TitleScreen(), ok -> {}, new ServerData("", "", ServerData.Type.OTHER)));
                        default -> throw new IllegalArgumentException("Unknown screen " + which);
                    }
                    var now = minecraft.gui.screen();
                    return Map.<String, Object>of("opened", which == null ? "" : which,
                            "screen", now == null ? "" : now.getClass().getSimpleName());
                });
                yield reply(live);
            }
            case "connect" -> {
                String address = Json.str(command, "address");
                if (address == null || address.isBlank()) {
                    throw new IllegalArgumentException("connect needs an address");
                }
                Map<String, Object> live = onGameThread(() -> {
                    // The real join path: the Direct Connect screen's Join only fires the
                    // callback handed to it, so drive ConnectScreen.startConnecting directly.
                    ServerData data = new ServerData("agentctl", address, ServerData.Type.OTHER);
                    net.minecraft.client.gui.screens.ConnectScreen.startConnecting(
                            new TitleScreen(),
                            minecraft,
                            net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(address),
                            data,
                            false,
                            null);
                    var now = minecraft.gui.screen();
                    return Map.<String, Object>of("joining", address,
                            "screen", now == null ? "" : now.getClass().getSimpleName());
                });
                yield reply(live);
            }
            case "key" -> {
                pressKeys(command, injector);
                yield reply(Map.of());
            }
            case "mouse" -> {
                pressButton((int) Json.num(command, "button", 1), Json.str(command, "action", "click"), injector);
                yield reply(Map.of());
            }
            case "invclick" -> {
                Map<String, Object> live = onGameThread(() -> {
                    if (minecraft.player == null || minecraft.level == null) {
                        return Map.of("ok", false, "error", "not in world");
                    }
                    int slot = (int) Json.num(command, "slot", -1);
                    int button = (int) Json.num(command, "button", 0);
                    String clickType = "PICKUP";
                    if (command.containsKey("type")) {
                        clickType = String.valueOf(command.get("type"));
                    }
                    var menu = minecraft.player.inventoryMenu;
                    var gm = minecraft.gameMode;
                    if (gm == null) {
                        return Map.of("ok", false, "error", "not in world");
                    }
                    try {
                        java.lang.reflect.Method click = null;
                        Class<?> enumParam = null;
                        for (java.lang.reflect.Method m : gm.getClass().getMethods()) {
                            if (!m.getName().equals("handleInventoryMouseClick") || m.getParameterCount() != 5) {
                                continue;
                            }
                            for (Class<?> t : m.getParameterTypes()) {
                                if (t.isEnum()) {
                                    enumParam = t;
                                    click = m;
                                    break;
                                }
                            }
                            if (click != null) {
                                break;
                            }
                        }
                        if (click == null) {
                            return Map.of("ok", false, "error", "no inventory click method found");
                        }
                        @SuppressWarnings({"unchecked", "rawtypes"})
                        Object clickEnum = Enum.valueOf((Class<? extends Enum>) enumParam, clickType);
                        Object[] args = new Object[click.getParameterCount()];
                        Class<?>[] types = click.getParameterTypes();
                        int[] ints = {menu.containerId, slot, button};
                        int seen = 0;
                        for (int i = 0; i < types.length; i++) {
                            if (types[i].isEnum()) {
                                args[i] = clickEnum;
                            } else if (types[i] == int.class) {
                                args[i] = ints[seen++];
                            } else {
                                args[i] = minecraft.player;
                            }
                        }
                        click.invoke(gm, args);
                        return Map.of("ok", true, "slot", slot, "containerId", menu.containerId);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        return Map.of("ok", false, "error", String.valueOf(e));
                    }
                });
                yield reply(live);
            }
            case "mousemove" -> {
                if (command.containsKey("x")) {
                    float[] size = windowSize();
                    injector.moveTo(
                            (float) Json.num(command, "x", 0) * size[0],
                            (float) Json.num(command, "y", 0) * size[1]);
                } else {
                    injector.look((float) Json.num(command, "dx", 0), (float) Json.num(command, "dy", 0));
                }
                yield reply(Map.of());
            }
            case "turn" -> {
                float scale = (float) Json.num(command, "scale", 8);
                injector.look(
                        (float) Json.num(command, "dyaw", 0) * scale,
                        (float) Json.num(command, "dpitch", 0) * scale);
                yield reply(Map.of());
            }
            case "type" -> {
                injector.text(Json.str(command, "text", ""));
                yield reply(Map.of());
            }
            case "shot" -> {
                String path = Json.str(command, "path");
                if (path == null || path.isBlank()) {
                    throw new IllegalArgumentException("A shot needs a path");
                }
                String[] size = shot(Path.of(path)).split(" ", -1);
                yield reply(Map.of("width", Integer.parseInt(size[0]), "height", Integer.parseInt(size[1])));
            }
            case "snapshot" -> reply(Map.of("png", snapshotBase64()));
            case "mapdata" -> {
                Map<String, Object> md = onGameThread(() -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    try {
                        if (minecraft.level == null || minecraft.player == null) {
                            out.put("inWorld", false);
                            return out;
                        }
                        out.put("inWorld", true);
                        Object best = null;
                        int bestSlot = -1;
                        try {
                            Object sel = minecraft.player.getInventory().getSelectedItem();
                            if (sel != null && sel.getClass().getName().toLowerCase(java.util.Locale.ROOT).contains("mapitem")) {
                                best = sel;
                                bestSlot = -2;
                            }
                        } catch (Exception ignored) {
                            // no held item or not readable
                        }
                        if (best == null) {
                            try {
                                Object inv = minecraft.player.getInventory();
                                Object items = inv.getClass().getField("items").get(inv);
                                if (items instanceof List<?> list) {
                                    for (int i = 0; i < Math.min(9, list.size()); i++) {
                                        Object s = list.get(i);
                                        if (s != null && s.getClass().getName().toLowerCase(java.util.Locale.ROOT).contains("mapitem")) {
                                            best = s;
                                            bestSlot = i;
                                            break;
                                        }
                                    }
                                }
                            } catch (Exception ignored) {
                                // no map in the hotbar
                            }
                        }
                        out.put("slot", bestSlot);
                        if (best == null) {
                            out.put("err", "no map item in hand or hotbar");
                            return out;
                        }
                        Class<?> msd = Class.forName("net.minecraft.world.level.saveddata.maps.MapItemSavedData");
                        Object data = null;
                        StringBuilder trail = new StringBuilder();
                        try {
                            Class<?> mi = Class.forName("net.minecraft.world.item.MapItem");
                            data = mi.getMethod("getMapData", best.getClass(), minecraft.level.getClass())
                                    .invoke(null, best, minecraft.level);
                            trail.append("r1 ");
                        } catch (Throwable t1) {
                            trail.append("r1:").append(t1.getClass().getSimpleName()).append(' ');
                            try {
                                Object comp = Class.forName("net.minecraft.core.component.DataComponents")
                                        .getField("MAP_ID").get(null);
                                Object idObj = best.getClass().getMethod("get", comp.getClass().getInterfaces()[0])
                                        .invoke(best, comp);
                                trail.append("id:").append(idObj == null ? "null" : idObj.getClass().getSimpleName()).append(' ');
                                if (idObj != null) {
                                    data = minecraft.level.getClass().getMethod("getMapData", idObj.getClass())
                                            .invoke(minecraft.level, idObj);
                                    trail.append("r2 ");
                                }
                            } catch (Throwable t2) {
                                trail.append("r2:").append(t2.getClass().getSimpleName()).append(' ');
                                try {
                                    Object nbt = best.getClass().getMethod("getTag").invoke(best);
                                    Object idInt = nbt.getClass().getMethod("getInt", String.class).invoke(nbt, "map");
                                    if (idInt instanceof Integer n && n >= 0) {
                                        data = minecraft.level.getClass().getMethod("getMapData", String.class)
                                                .invoke(minecraft.level, "map_" + n);
                                        trail.append("r3 ");
                                    }
                                } catch (Throwable t3) {
                                    trail.append("r3:").append(t3.getClass().getSimpleName()).append(' ');
                                    for (java.lang.reflect.Field f : minecraft.level.getClass().getFields()) {
                                        try {
                                            Object v = f.get(minecraft.level);
                                            if (v instanceof Map<?, ?> m && !m.isEmpty()) {
                                                Object first = m.values().iterator().next();
                                                if (msd.isInstance(first)) {
                                                    data = first;
                                                    trail.append("r4:").append(f.getName()).append(' ');
                                                    break;
                                                }
                                            }
                                        } catch (Throwable ignored) {
                                            // map data not reachable via this field
                                        }
                                    }
                                }
                            }
                        }
                        out.put("trail", trail.toString());
                        if (data == null) {
                            out.put("err", "no map data resolved");
                            return out;
                        }
                        byte[] colors;
                        try {
                            colors = (byte[]) msd.getField("colors").get(data);
                        } catch (NoSuchFieldException nf) {
                            java.lang.reflect.Field f = msd.getDeclaredField("colors");
                            f.setAccessible(true);
                            colors = (byte[]) f.get(data);
                        }
                        out.put("size", colors.length);
                        out.put("colors", Base64.getEncoder().encodeToString(colors));
                    } catch (Throwable t) {
                        out.put("err", String.valueOf(t));
                    }
                    return out;
                });
                yield reply(md);
            }
            case "watch" -> {
                watch(command);
                yield reply(Map.of());
            }
            case "release" -> {
                releaseAll();
                yield reply(Map.of());
            }
            case "panic" -> {
                releaseAll();
                LOGGER.warn("Agent-control panic: {}", Json.str(command, "reason", "unspecified"));
                yield reply(Map.of());
            }
            default -> throw new IllegalArgumentException("Unknown command " + name);
        };
    }

private String playerName(Object info) throws Exception {
        Object profile = null;
        for (String name : List.of("getProfile", "profile")) {
            try {
                profile = info.getClass().getMethod(name).invoke(info);
                break;
            } catch (Exception ignored) {
                // try the next candidate name
            }
        }
        Object target = profile == null ? info : profile;
        for (String name : List.of("getName", "name")) {
            try {
                Object value = target.getClass().getMethod(name).invoke(target);
                if (value instanceof String s && !s.isEmpty()) {
                    return s;
                }
            } catch (Exception ignored) {
                // try the next candidate name
            }
        }
        return String.valueOf(target);
    }

    private String chatTail(Object gui) throws Exception {
        Object comp = null;
        for (var field : gui.getClass().getDeclaredFields()) {
            if (field.getName().equals("chat")) {
                field.setAccessible(true);
                comp = field.get(gui);
            }
        }
        if (comp == null) {
            return "";
        }
        for (String name : List.of("recentMessages", "chatStrings", "messages", "allMessages", "log")) {
            try {
                var field = comp.getClass().getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(comp);
                if (value instanceof java.util.List<?> list && !list.isEmpty()) {
                    StringBuilder tail = new StringBuilder();
                    for (int i = Math.max(0, list.size() - 10); i < list.size(); i++) {
                        if (tail.length() > 0) {
                            tail.append(" || ");
                        }
                        tail.append(chatText(list.get(i)));
                    }
                    return tail.toString();
                }
            } catch (NoSuchFieldException ignored) {
                // try the next candidate name
            }
        }
        return "";
    }

    private String chatText(Object entry) {
        for (String name : List.of("message", "text", "component")) {
            try {
                var field = entry.getClass().getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(entry);
                if (value instanceof net.minecraft.network.chat.Component component) {
                    String s = component.getString();
                    return s.length() > 160 ? s.substring(0, 160) : s;
                }
            } catch (Exception ignored) {
                // try the next candidate name
            }
        }
        String s = String.valueOf(entry);
        return s.length() > 160 ? s.substring(0, 160) : s;
    }

    private static void sleep(long millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    /** Every key and button this listener holds goes up; the game sees them leave, like a player's. */
    private synchronized void releaseAll() {
        SdlInjector injector = input;
        if (injector == null) {
            return;
        }
        for (HeldKey key : List.copyOf(heldKeys)) {
            injector.key(key.scancode(), key.keycode(), false);
        }
        heldKeys.clear();
        for (int button : List.copyOf(heldButtons)) {
            injector.mouseButton(button, false);
        }
        heldButtons.clear();
    }

    private void pressKeys(Map<String, Object> command, SdlInjector injector) throws IOException {
        String action = Json.str(command, "action", "tap");
        int times = (int) Json.num(command, "times", 1);
        long interval = (long) (Json.num(command, "interval_s", 0.1) * 1000);
        for (int at = 0; at < Math.max(1, times); at++) {
            if (at > 0) {
                sleep(interval);
            }
            if (command.containsKey("scancode")) {
                pressRaw(
                        (int) Json.num(command, "scancode", 0),
                        (int) Json.num(command, "keycode", 0),
                        action,
                        injector);
            } else {
                int @Nullable [] code = Keys.code(Json.str(command, "key", ""));
                if (code == null) {
                    throw new IllegalArgumentException("Unknown key name");
                }
                pressRaw(code[0], code[1], action, injector);
            }
        }
    }

    private void pressRaw(int scancode, int keycode, String action, SdlInjector injector) throws IOException {
        if (action.equals("down") || action.equals("tap")) {
            synchronized (this) {
                injector.key(scancode, keycode, true);
                heldKeys.add(new HeldKey(scancode, keycode));
            }
        }
        if (action.equals("up") || action.equals("tap")) {
            if (action.equals("tap")) {
                sleep(50);
            }
            synchronized (this) {
                injector.key(scancode, keycode, false);
                heldKeys.removeIf(key -> key.scancode() == scancode && key.keycode() == keycode);
            }
        }
    }

    private void pressButton(int button, String action, SdlInjector injector) {
        if (action.equals("down") || action.equals("click")) {
            synchronized (this) {
                injector.mouseButton(button, true);
                heldButtons.add(button);
            }
        }
        if (action.equals("up") || action.equals("click")) {
            synchronized (this) {
                injector.mouseButton(button, false);
                heldButtons.remove(button);
            }
        }
    }

    private synchronized void watch(Map<String, Object> command) {
        stopWatch();
        if (!(command.get("on") instanceof Boolean on) || !on) {
            return;
        }
        String dir = Json.str(command, "dir");
        if (dir == null || dir.isBlank()) {
            throw new IllegalArgumentException("A watch needs a dir");
        }
        long interval = (long) (Json.num(command, "interval_s", 2) * 1000);
        watcher = Thread.ofPlatform()
                .name("Incari agent control snapshots")
                .daemon()
                .start(() -> {
                    long at = 0;
                    while (!Thread.currentThread().isInterrupted()) {
                        long start = System.currentTimeMillis();
                        try {
                            shot(Path.of(dir).resolve("shot-" + String.format("%04d", at++) + ".png"));
                        } catch (IOException | RuntimeException e) {
                            LOGGER.warn("A watched snapshot failed", e);
                        }
                        long spent = System.currentTimeMillis() - start;
                        if (spent < interval) {
                            try {
                                Thread.sleep(interval - spent);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                    }
                });
    }

    private synchronized void stopWatch() {
        Thread running = watcher;
        if (running != null) {
            running.interrupt();
            watcher = null;
        }
    }

    /** Best-effort render-thread flag for shot diagnostics; reflection keeps it compile-safe. */
    private String renderThreadFlag() {
        for (String name : new String[] {
                "net.minecraft.client.renderer.RenderSystem",
                "com.mojang.blaze3d.systems.RenderSystem",
                "com.mojang.renderpearl.RenderSystem"}) {
            try {
                Class<?> rs = Class.forName(name);
                return name + " isOnRenderThread=" + rs.getMethod("isOnRenderThread").invoke(null);
            } catch (Throwable ignored) {
                // try the next home
            }
        }
        StringBuilder names = new StringBuilder("RenderSystem not found; game thread ")
                .append(Thread.currentThread().getName())
                .append("; threads:");
        int added = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (added++ >= 14) {
                break;
            }
            names.append(' ').append(t.getName());
        }
        return names.toString();
    }

    private String shot(Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        CompletableFuture<String> written = new CompletableFuture<>();
        onGameThread(() -> {
            Screenshot.takeScreenshot(minecraft.gameRenderer.mainRenderTarget(), image -> {
                try (NativeImage owned = image) {
                    owned.writeToFile(file);
                    written.complete(owned.getWidth() + " " + owned.getHeight());
                } catch (IOException | RuntimeException e) {
                    written.completeExceptionally(e);
                }
            });
            return "";
        });
        try {
            return written.get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IOException("The screenshot wasn't written after 20s (game render thread: " + renderThreadFlag() + ")", e);
        }
    }

    /** The current frame as base64 PNG, written through a scratch file and read straight back. */
    private String snapshotBase64() throws IOException {
        Path scratch = Files.createTempFile("agentctl-shot", ".png");
        try {
            shot(scratch);
            return Base64.getEncoder().encodeToString(Files.readAllBytes(scratch));
        } finally {
            Files.deleteIfExists(scratch);
        }
    }

    private float[] windowSize() {
        return onGameThread(() -> new float[] {
            minecraft.getWindow().getScreenWidth(), minecraft.getWindow().getScreenHeight()
        });
    }

    private int framesPerSecond() {
        return minecraft.getFps();
    }

    /** One bad widget no longer blanks the whole dump: each is isolated, named, and counted. */
    private static String collectWidgetsSafe(ContainerEventHandler parent, List<Map<String, Object>> out, int depth) {
        String problem = "";
        if (depth > 8) {
            return "walk stopped at depth 8";
        }
        for (var child : parent.children()) {
            if (child instanceof AbstractWidget widget) {
                try {
                    out.add(Map.of(
                            "text",
                            widget.getMessage().getString(),
                            "cls",
                            widget.getClass().getSimpleName(),
                            "x",
                            widget.getX(),
                            "y",
                            widget.getY(),
                            "w",
                            widget.getWidth(),
                            "h",
                            widget.getHeight()));
                } catch (RuntimeException e) {
                    out.add(Map.of("cls", widget.getClass().getSimpleName(), "error", String.valueOf(e)));
                    problem = problem.isEmpty() ? "widget threw: " + e : problem;
                }
            }
            if (child instanceof ContainerEventHandler container) {
                String sub = collectWidgetsSafe(container, out, depth + 1);
                if (!sub.isEmpty() && problem.isEmpty()) {
                    problem = sub;
                }
            }
        }
        return problem;
    }

    private static int @Nullable [] findWidgetCenter(ContainerEventHandler parent, String want) {
        int @Nullable [] exact = findWidget(parent, want, true);
        return exact != null ? exact : findWidget(parent, want, false);
    }

    private static int @Nullable [] findWidget(ContainerEventHandler parent, String want, boolean exact) {
        for (var child : parent.children()) {
            if (child instanceof AbstractWidget widget) {
                String text = widget.getMessage().getString();
                boolean hit = exact ? text.equals(want) : text.contains(want);
                if (hit) {
                    return new int[] {widget.getX() + widget.getWidth() / 2, widget.getY() + widget.getHeight() / 2};
                }
            }
            if (child instanceof ContainerEventHandler container) {
                int @Nullable [] found = findWidget(container, want, exact);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String blockName(BlockState state) {
        return state.getBlock().getName().getString();
    }

    /** The block's registry id, like minecraft:lava, rather than its display name. */
    private static String blockId(BlockState state) {
        try {
            return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        } catch (Throwable e) {
            return blockName(state);
        }
    }

    /** The item's registry id, like minecraft:iron_pickaxe. */
    private static String itemId(net.minecraft.world.item.ItemStack stack) {
        try {
            return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        } catch (Throwable e) {
            return stack.getItem().toString();
        }
    }

    /** The entity type's registry id, like minecraft:enderman. */
    private static String entityName(net.minecraft.world.entity.Entity entity) {
        try {
            return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        } catch (Throwable e) {
            return entity.getName().getString();
        }
    }

    private static double r2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private @Nullable SdlInjector injector() {
        SdlInjector current = input;
        if (current == null) {
            int windowId = onGameThread(() -> SDLVideo.SDL_GetWindowID(minecraft.getWindow().handle()));
            current = new SdlInjector(windowId);
            current.focus();
            input = current;
        }
        return current;
    }

    private <T> T onGameThread(java.util.function.Supplier<T> task) {
        try {
            return minecraft.submit(task).get(1, TimeUnit.MINUTES);
        } catch (Exception e) {
            throw new IllegalStateException("An agent-control command failed on the game thread", e);
        }
    }

    private static String reply(Map<String, Object> fields) {
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("ok", true);
        all.putAll(fields);
        return Json.write(all);
    }

    private static String error(String why) {
        return Json.write(Map.of("ok", false, "error", why));
    }

    /** The token: 32 hex digits read from the file, generated 0600 there when it's missing. */
    private static String readToken(Path file) throws IOException {
        if (Files.isRegularFile(file)) {
            String read = Files.readString(file).strip();
            if (!read.isEmpty()) {
                return read;
            }
        }
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder hex = new StringBuilder(32);
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, hex.toString(), StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException e) {
            // Permissions aren't supported here; the file stays in the game directory, 127.0.0.1 only.
        }
        return hex.toString();
    }

    /** The agentctl token check: constant time, hex decoded, so timing leaks nothing. */
    private static boolean sameToken(String given, String token) {
        try {
            return given.length() == token.length()
                    && MessageDigest.isEqual(hex(given), hex(token));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] hex(String digits) {
        int n = digits.length() / 2;
        byte[] out = new byte[n];
        for (int at = 0; at < n; at++) {
            out[at] = (byte) Integer.parseInt(digits.substring(at * 2, at * 2 + 2), 16);
        }
        return out;
    }

    private static Minecraft waitForGame() {
        while (true) {
            Minecraft instance = Minecraft.getInstance();
            if (instance != null) {
                return instance;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted", e);
            }
        }
    }

    /** SDL key names, as scancode (the physical key) and keycode (what it types on a US layout). */
    private static final class Keys {
        private static final Map<String, int[]> NAMES = new LinkedHashMap<>();

        static {
            for (int at = 0; at < 26; at++) {
                NAMES.put(String.valueOf((char) ('a' + at)), new int[] {4 + at, 'a' + at});
            }
            for (int at = 0; at < 10; at++) {
                NAMES.put(String.valueOf((char) ('0' + at)), new int[] {30 + at, '0' + at});
            }
            NAMES.put("space", new int[] {44, 32});
            NAMES.put("enter", new int[] {40, 13});
            NAMES.put("return", new int[] {40, 13});
            NAMES.put("escape", new int[] {41, 27});
            NAMES.put("tab", new int[] {43, 9});
            NAMES.put("backspace", new int[] {42, 8});
            NAMES.put("lshift", new int[] {225, 0x400000E1});
            NAMES.put("rshift", new int[] {229, 0x400000E5});
            NAMES.put("lctrl", new int[] {224, 0x400000E0});
            NAMES.put("lalt", new int[] {226, 0x400000E2});
            NAMES.put("up", new int[] {82, 0x40000052});
            NAMES.put("down", new int[] {81, 0x40000051});
            NAMES.put("left", new int[] {80, 0x40000050});
            NAMES.put("right", new int[] {79, 0x4000004F});
            for (int at = 0; at < 12; at++) {
                NAMES.put("f" + (at + 1), new int[] {58 + at, 0x4000003A + at});
            }
            NAMES.put("minus", new int[] {45, '-'});
            NAMES.put("equals", new int[] {46, '='});
            NAMES.put("comma", new int[] {54, ','});
            NAMES.put("period", new int[] {55, '.'});
            NAMES.put("slash", new int[] {56, '/'});
            NAMES.put("semicolon", new int[] {51, ';'});
            NAMES.put("apostrophe", new int[] {52, '\''});
            NAMES.put("bracketleft", new int[] {47, '['});
            NAMES.put("bracketright", new int[] {48, ']'});
            NAMES.put("grave", new int[] {53, '`'});
            NAMES.put("backslash", new int[] {49, '\\'});
        }

        private Keys() {}

        private static int @Nullable [] code(String name) {
            return NAMES.get(name.strip().toLowerCase(java.util.Locale.ROOT));
        }
    }

    /** The one line of JSON the protocol needs: flat objects with strings, numbers and booleans. */
    private static final class Json {
        private Json() {}

        private static Map<String, Object> parse(String line) {
            Map<String, Object> out = new LinkedHashMap<>();
            String text = line.strip();
            if (!text.startsWith("{") || !text.endsWith("}")) {
                throw new IllegalArgumentException("A command is one JSON object");
            }
            String body = text.substring(1, text.length() - 1);
            int at = 0;
            while (at < body.length()) {
                at = skipSpace(body, at);
                if (at >= body.length()) {
                    break;
                }
                if (body.charAt(at) != '"') {
                    throw new IllegalArgumentException("A command's fields are quoted names");
                }
                int[] nameEnd = string(body, at);
                String name = string(body, nameEnd[0], nameEnd[1]);
                at = skipSpace(body, nameEnd[1] + 1); // past the closing quote
                if (at >= body.length() || body.charAt(at) != ':') {
                    throw new IllegalArgumentException("A field needs its value");
                }
                at = skipSpace(body, at + 1);
                if (at < body.length() && body.charAt(at) == '"') {
                    int[] valueEnd = string(body, at);
                    out.put(name, string(body, valueEnd[0], valueEnd[1]));
                    at = skipSpace(body, valueEnd[1] + 1); // past the closing quote
                } else if (at < body.length() && (body.charAt(at) == 't' || body.charAt(at) == 'f')) {
                    String word = body.startsWith("true", at) ? "true" : "false";
                    out.put(name, word.equals("true"));
                    at += word.length();
                    at = skipSpace(body, at);
                } else {
                    int end = at;
                    while (end < body.length() && "+-0123456789.eE".indexOf(body.charAt(end)) >= 0) {
                        end++;
                    }
                    if (end == at) {
                        throw new IllegalArgumentException("A field needs its value");
                    }
                    out.put(name, Double.parseDouble(body.substring(at, end)));
                    at = skipSpace(body, end);
                }
                if (at < body.length() && body.charAt(at) == ',') {
                    at = skipSpace(body, at + 1);
                } else if (at < body.length()) {
                    throw new IllegalArgumentException("Fields are separated by commas");
                }
            }
            return out;
        }

        /** Reads a JSON string, escapes included, as the slice between the two indexes. */
        private static int[] string(String body, int start) {
            boolean escaped = false;
            for (int at = start + 1; at < body.length(); at++) {
                char c = body.charAt(at);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    return new int[] {start + 1, at};
                }
            }
            throw new IllegalArgumentException("An unterminated string");
        }

        private static String string(String body, int from, int endAt) {
            StringBuilder out = new StringBuilder();
            boolean escaped = false;
            for (int at = from; at < endAt; at++) {
                char c = body.charAt(at);
                if (escaped) {
                    out.append(switch (c) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        case 'r' -> '\r';
                        case 'b' -> '\b';
                        case 'f' -> '\f';
                        case 'u' -> (char) Integer.parseInt(body.substring(at + 1, at + 5), 16);
                        default -> c;
                    });
                    if (c == 'u') {
                        at += 4;
                    }
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }

        private static int skipSpace(String body, int at) {
            while (at < body.length() && Character.isWhitespace(body.charAt(at))) {
                at++;
            }
            return at;
        }

        private static @Nullable String str(Map<String, Object> fields, String name) {
            Object value = fields.get(name);
            return value instanceof String text ? text : null;
        }

        private static String str(Map<String, Object> fields, String name, String fallback) {
            Object value = fields.get(name);
            return value instanceof String text ? text : fallback;
        }

        private static double num(Map<String, Object> fields, String name, double fallback) {
            Object value = fields.get(name);
            return value instanceof Number number ? number.doubleValue() : fallback;
        }

        private static String write(Map<String, Object> fields) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, Object> field : fields.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append('"').append(escape(field.getKey())).append("\":");
                writeValue(out, field.getValue());
            }
            return out.append('}').toString();
        }

        private static void writeValue(StringBuilder out, Object value) {
            switch (value) {
                case null -> out.append("null");
                case String text -> out.append('"').append(escape(text)).append('"');
                case Boolean flag -> out.append(flag);
                case Map<?, ?> nested -> {
                    out.append('{');
                    boolean first = true;
                    for (Map.Entry<?, ?> entry : nested.entrySet()) {
                        if (!first) {
                            out.append(',');
                        }
                        first = false;
                        out.append('"').append(escape(String.valueOf(entry.getKey()))).append("\":");
                        writeValue(out, entry.getValue());
                    }
                    out.append('}');
                }
                case Iterable<?> list -> {
                    out.append('[');
                    boolean first = true;
                    for (Object item : list) {
                        if (!first) {
                            out.append(',');
                        }
                        first = false;
                        writeValue(out, item);
                    }
                    out.append(']');
                }
                default -> out.append(value);
            }
        }

        private static String escape(String text) {
            return text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
        }
    }
}
