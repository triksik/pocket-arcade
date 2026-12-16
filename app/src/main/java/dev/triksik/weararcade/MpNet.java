package dev.triksik.weararcade;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Pocket Arcade multiplayer, protocol PA1 (see PROTOCOL.md).
 * UDP broadcast on the LAN, host owns roster/start/results,
 * everyone simulates their own game from a shared seed.
 * Max 6 players per room. UI polls the public state each frame;
 * all collections are guarded by {@code lock}.
 */
class MpNet {
    static final int PORT = 47474;
    static final int MAX_PLAYERS = 6;

    static final int IDLE = 0, HOST = 1, JOINING = 2, CLIENT = 3;

    static class Player {
        String id, name;
        int slot;
        InetAddress addr;
        int port = PORT;
        int score, aux;
        boolean alive = true, finished = false;
        long lastSeen;
    }

    static class RoomInfo {
        String room, hostName, hostId, game;
        int count;
        InetAddress addr;
        int port = PORT;
        long lastSeen;
    }

    // Desktop test hooks (unset on Android): pa.port overrides the UDP
    // port and pa.peers="127.0.0.1:47501,..." emulates broadcast with
    // unicast, so several instances can play on one machine.
    final int myPort = Integer.getInteger("pa.port", PORT);

    final Object lock = new Object();
    final String myId;
    final String myName;

    volatile int mode = IDLE;
    volatile String room = "";
    volatile String game = "flappy";
    volatile int mySlot = -1;
    volatile boolean roomFull = false;
    volatile boolean hostGone = false;

    // Pending race start, consumed by the UI.
    volatile long pendingStartAt = 0;
    volatile long pendingSeed = 0;
    volatile String pendingGame = "";

    final Map<String, Player> roster = new LinkedHashMap<>();
    final Map<String, RoomInfo> rooms = new LinkedHashMap<>();
    volatile List<Player> result = null;

    private DatagramSocket socket;
    private Thread rxThread, timerThread;
    private volatile boolean running = false;
    private String hostId = "";
    private InetAddress hostAddr;
    private int hostPort = PORT;
    private long lastAnnounce = 0, lastJoinTry = 0, lastPing = 0;
    private int startResends = 0;
    private String startMsg = "";
    private boolean racing = false;
    private final Random random = new Random();

    MpNet(String name) {
        myId = String.format("%06x", random.nextInt(0xFFFFFF));
        String clean = name == null ? "Watch" : name.replaceAll("[^A-Za-z0-9 ]", "").trim();
        if (clean.isEmpty()) clean = "Watch";
        myName = clean.length() > 12 ? clean.substring(0, 12) : clean;
    }

    // ---------- lifecycle ----------
    synchronized void start() {
        if (running) return;
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(myPort));
        } catch (Exception e) {
            socket = null;
            return;
        }
        running = true;
        rxThread = new Thread(new Runnable() {
            @Override public void run() { receiveLoop(); }
        }, "mp-rx");
        rxThread.setDaemon(true);
        rxThread.start();
        timerThread = new Thread(new Runnable() {
            @Override public void run() { timerLoop(); }
        }, "mp-timer");
        timerThread.setDaemon(true);
        timerThread.start();
    }

    synchronized void stop() {
        leave();
        running = false;
        if (socket != null) socket.close();
        socket = null;
    }

    boolean isRunning() {
        return running && socket != null;
    }

    // ---------- room control ----------
    void hostRoom(String gameChoice) {
        start();
        synchronized (lock) {
            mode = HOST;
            game = gameChoice;
            room = String.format("%04d", random.nextInt(10000));
            mySlot = 0;
            hostId = myId;
            roomFull = false;
            hostGone = false;
            racing = false;
            result = null;
            roster.clear();
            Player me = new Player();
            me.id = myId;
            me.name = myName;
            me.slot = 0;
            me.lastSeen = System.currentTimeMillis();
            roster.put(myId, me);
        }
        announce();
        broadcastRoster();
    }

    void setGame(String gameChoice) {
        game = gameChoice;
        if (mode == HOST) {
            announce();
            broadcastRoster();
        }
    }

    void joinRoom(RoomInfo info) {
        start();
        synchronized (lock) {
            mode = JOINING;
            room = info.room;
            game = info.game;
            hostId = info.hostId;
            hostAddr = info.addr;
            hostPort = info.port;
            mySlot = -1;
            roomFull = false;
            hostGone = false;
            racing = false;
            result = null;
            roster.clear();
        }
        sendJoin();
    }

    void leave() {
        if (mode != IDLE) sendBroadcast( msg("LEAVE", ""));
        synchronized (lock) {
            mode = IDLE;
            room = "";
            mySlot = -1;
            racing = false;
            roster.clear();
            result = null;
        }
    }

    /** Host only: start the race for everyone. */
    void startRace() {
        if (mode != HOST) return;
        long seed = (random.nextInt() & 0x7FFFFFFF) | 1;
        synchronized (lock) {
            racing = true;
            result = null;
            for (Player p : roster.values()) {
                p.score = 0;
                p.aux = 0;
                p.alive = true;
                p.finished = false;
            }
        }
        startMsg = msg("START", game + "|" + seed + "|3000");
        startResends = 3;
        pendingGame = game;
        pendingSeed = seed;
        pendingStartAt = System.currentTimeMillis() + 3000;
    }

    /** Host only: finish now with current scores. */
    void endRace() {
        if (mode != HOST) return;
        List<Player> ranking;
        synchronized (lock) {
            racing = false;
            ranking = new ArrayList<>(roster.values());
        }
        Collections.sort(ranking, new Comparator<Player>() {
            @Override
            public int compare(Player a, Player b) {
                if (a.finished != b.finished) return a.finished ? -1 : 1;
                return Integer.compare(b.score, a.score);
            }
        });
        StringBuilder sb = new StringBuilder();
        for (Player p : ranking) {
            if (sb.length() > 0) sb.append(';');
            sb.append(p.slot).append(':').append(p.score);
        }
        String m = msg("RESULT", sb.toString());
        for (int i = 0; i < 3; i++) sendBroadcast( m);
        result = ranking;
    }

    void sendState(int score, boolean alive, int aux) {
        updateSelf(score, alive, aux, false);
        String m = msg("STATE", score + "|" + (alive ? 1 : 0) + "|" + aux);
        sendBroadcast( m);
        if (mode == CLIENT && hostAddr != null) send(hostAddr, hostPort, m);
    }

    void sendFinish(int score) {
        updateSelf(score, false, 0, true);
        String m = msg("FINISH", String.valueOf(score));
        for (int i = 0; i < 3; i++) {
            sendBroadcast( m);
            if (mode == CLIENT && hostAddr != null) send(hostAddr, hostPort, m);
        }
        maybeAutoResult();
    }

    private void updateSelf(int score, boolean alive, int aux, boolean finished) {
        synchronized (lock) {
            Player me = roster.get(myId);
            if (me != null) {
                me.score = score;
                me.alive = alive;
                me.aux = aux;
                if (finished) me.finished = true;
                me.lastSeen = System.currentTimeMillis();
            }
        }
    }

    List<Player> rosterList() {
        synchronized (lock) {
            List<Player> list = new ArrayList<>(roster.values());
            Collections.sort(list, new Comparator<Player>() {
                @Override public int compare(Player a, Player b) {
                    return Integer.compare(a.slot, b.slot);
                }
            });
            return list;
        }
    }

    List<RoomInfo> roomList() {
        synchronized (lock) {
            return new ArrayList<>(rooms.values());
        }
    }

    // ---------- wire ----------
    private String msg(String type, String payload) {
        return "PA1|" + type + "|" + room + "|" + myId + "|" + myName + "|" + payload;
    }

    /**
     * Global broadcast plus every interface's subnet broadcast.
     * Some Wi-Fi networks/APs drop 255.255.255.255 but pass the
     * subnet broadcast, and vice versa — send to all of them.
     */
    private List<InetAddress> broadcastAddrs() {
        List<InetAddress> addrs = new ArrayList<>();
        try {
            addrs.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        try {
            java.util.Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                for (InterfaceAddress ia : iface.getInterfaceAddresses()) {
                    InetAddress b = ia.getBroadcast();
                    if (b != null && !addrs.contains(b)) addrs.add(b);
                }
            }
        } catch (Exception ignored) {
        }
        return addrs;
    }

    private void sendBroadcast(String text) {
        String peers = System.getProperty("pa.peers");
        if (peers != null) {
            for (String peer : peers.split(",")) {
                String[] hp = peer.trim().split(":");
                if (hp.length == 2) {
                    try {
                        send(InetAddress.getByName(hp[0]), Integer.parseInt(hp[1]), text);
                    } catch (Exception ignored) {
                    }
                }
            }
            return;
        }
        for (InetAddress addr : broadcastAddrs()) send(addr, text);
    }

    private void send(InetAddress addr, String text) {
        send(addr, PORT, text);
    }

    private void send(InetAddress addr, int port, String text) {
        DatagramSocket s = socket;
        if (s == null || addr == null) return;
        try {
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            s.send(new DatagramPacket(data, data.length, addr, port));
        } catch (Exception ignored) {
        }
    }

    private void announce() {
        int count;
        synchronized (lock) {
            count = roster.size();
        }
        sendBroadcast( msg("ANNOUNCE",
                game + "|" + count + "|" + (racing ? "playing" : "lobby")));
    }

    private void broadcastRoster() {
        StringBuilder sb = new StringBuilder(game);
        synchronized (lock) {
            for (Player p : rosterListLocked()) {
                sb.append(';').append(p.slot).append(':').append(p.id).append(':').append(p.name);
            }
        }
        sendBroadcast( msg("ROSTER", sb.toString()));
    }

    private List<Player> rosterListLocked() {
        List<Player> list = new ArrayList<>(roster.values());
        Collections.sort(list, new Comparator<Player>() {
                @Override public int compare(Player a, Player b) {
                    return Integer.compare(a.slot, b.slot);
                }
            });
        return list;
    }

    private void sendJoin() {
        if (hostAddr != null) send(hostAddr, hostPort, msg("JOIN", ""));
        lastJoinTry = System.currentTimeMillis();
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        while (running) {
            try {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                socket.receive(packet);
                String text = new String(packet.getData(), 0, packet.getLength(),
                        StandardCharsets.UTF_8);
                handle(text, packet.getAddress(), packet.getPort());
            } catch (Exception e) {
                if (!running) return;
            }
        }
    }

    private void handle(String text, InetAddress from, int fromPort) {
        String[] f = text.split("\\|", -1);
        if (f.length < 6 || !"PA1".equals(f[0])) return;
        String type = f[1], msgRoom = f[2], senderId = f[3], senderName = f[4];
        if (senderId.equals(myId)) return;
        long now = System.currentTimeMillis();

        switch (type) {
            case "ANNOUNCE": {
                if (mode == HOST) return;
                if (f.length < 8) return;
                synchronized (lock) {
                    RoomInfo info = rooms.get(msgRoom + senderId);
                    if (info == null) {
                        info = new RoomInfo();
                        info.room = msgRoom;
                        info.hostId = senderId;
                        rooms.put(msgRoom + senderId, info);
                    }
                    info.hostName = senderName;
                    info.game = f[5];
                    try { info.count = Integer.parseInt(f[6]); } catch (Exception ignored) {}
                    info.addr = from;
                    info.port = fromPort;
                    info.lastSeen = now;
                }
                break;
            }
            case "JOIN": {
                if (mode != HOST || !msgRoom.equals(room)) return;
                synchronized (lock) {
                    Player existing = roster.get(senderId);
                    if (existing != null) {
                        existing.addr = from;
                        existing.port = fromPort;
                        existing.lastSeen = now;
                        send(from, fromPort, msg("WELCOME", existing.slot + "|" + game));
                        return;
                    }
                    if (roster.size() >= MAX_PLAYERS) {
                        send(from, fromPort, msg("FULL", ""));
                        return;
                    }
                    boolean[] used = new boolean[MAX_PLAYERS];
                    for (Player p : roster.values()) used[p.slot] = true;
                    int slot = 0;
                    while (slot < MAX_PLAYERS && used[slot]) slot++;
                    Player p = new Player();
                    p.id = senderId;
                    p.name = senderName;
                    p.slot = slot;
                    p.addr = from;
                    p.port = fromPort;
                    p.lastSeen = now;
                    roster.put(senderId, p);
                    send(from, fromPort, msg("WELCOME", slot + "|" + game));
                }
                broadcastRoster();
                announce();
                break;
            }
            case "WELCOME": {
                if (mode != JOINING || !msgRoom.equals(room)) return;
                try {
                    mySlot = Integer.parseInt(f[5]);
                } catch (Exception ignored) {}
                if (f.length > 6) game = f[6];
                hostAddr = from;
                hostPort = fromPort;
                mode = CLIENT;
                synchronized (lock) {
                    Player me = new Player();
                    me.id = myId;
                    me.name = myName;
                    me.slot = mySlot;
                    me.lastSeen = now;
                    roster.put(myId, me);
                }
                break;
            }
            case "FULL": {
                if (mode == JOINING && msgRoom.equals(room)) roomFull = true;
                break;
            }
            case "ROSTER": {
                if (mode != CLIENT || !msgRoom.equals(room)) return;
                // payload: game;slot:name;slot:name  (names have no ';' or ':')
                String payload = joinFrom(f, 5);
                String[] parts = payload.split(";");
                if (parts.length > 0) game = parts[0];
                synchronized (lock) {
                    Map<Integer, Player> bySlot = new LinkedHashMap<>();
                    for (Player p : roster.values()) bySlot.put(p.slot, p);
                    Map<String, Player> next = new LinkedHashMap<>();
                    for (int i = 1; i < parts.length; i++) {
                        int colon = parts[i].indexOf(':');
                        if (colon < 0) continue;
                        int slot;
                        try {
                            slot = Integer.parseInt(parts[i].substring(0, colon));
                        } catch (Exception e) {
                            continue;
                        }
                        String rest = parts[i].substring(colon + 1);
                        int colon2 = rest.indexOf(':');
                        String pid = colon2 < 0 ? "slot" + slot : rest.substring(0, colon2);
                        String name = colon2 < 0 ? rest : rest.substring(colon2 + 1);
                        Player p = bySlot.get(slot);
                        if (p == null) {
                            p = new Player();
                            p.slot = slot;
                            p.id = pid;
                        }
                        p.name = name;
                        p.id = pid;
                        p.lastSeen = now;
                        next.put(p.id, p);
                    }
                    roster.clear();
                    roster.putAll(next);
                }
                break;
            }
            case "START": {
                if (mode != CLIENT || !msgRoom.equals(room) || f.length < 8) return;
                if (pendingStartAt > now) return; // duplicate
                try {
                    pendingGame = f[5];
                    game = f[5];
                    pendingSeed = Long.parseLong(f[6]);
                    pendingStartAt = now + Long.parseLong(f[7]);
                    racing = true;
                    result = null;
                    synchronized (lock) {
                        for (Player p : roster.values()) {
                            p.score = 0;
                            p.aux = 0;
                            p.alive = true;
                            p.finished = false;
                        }
                    }
                } catch (Exception ignored) {}
                break;
            }
            case "STATE": {
                if (!msgRoom.equals(room) || f.length < 8) return;
                boolean relayed = f.length > 8 && "r".equals(f[8]);
                synchronized (lock) {
                    Player p = roster.get(senderId);
                    if (p == null) p = findByNameLocked(senderName);
                    if (p != null) {
                        try {
                            p.score = Integer.parseInt(f[5]);
                            p.alive = "1".equals(f[6]);
                            p.aux = Integer.parseInt(f[7]);
                        } catch (Exception ignored) {}
                        p.lastSeen = now;
                    }
                }
                if (mode == HOST && !relayed) {
                    sendBroadcast( text + "|r");
                }
                break;
            }
            case "FINISH": {
                if (!msgRoom.equals(room) || f.length < 6) return;
                boolean relayed = f.length > 6 && "r".equals(f[6]);
                synchronized (lock) {
                    Player p = roster.get(senderId);
                    if (p == null) p = findByNameLocked(senderName);
                    if (p != null) {
                        try { p.score = Integer.parseInt(f[5]); } catch (Exception ignored) {}
                        p.alive = false;
                        p.finished = true;
                        p.lastSeen = now;
                    }
                }
                if (mode == HOST && !relayed) sendBroadcast( text + "|r");
                maybeAutoResult();
                break;
            }
            case "RESULT": {
                if (mode != CLIENT || !msgRoom.equals(room)) return;
                String payload = joinFrom(f, 5);
                List<Player> ranking = new ArrayList<>();
                synchronized (lock) {
                    Map<Integer, Player> bySlot = new LinkedHashMap<>();
                    for (Player p : roster.values()) bySlot.put(p.slot, p);
                    for (String part : payload.split(";")) {
                        int colon = part.indexOf(':');
                        if (colon < 0) continue;
                        try {
                            int slot = Integer.parseInt(part.substring(0, colon));
                            int sc = Integer.parseInt(part.substring(colon + 1));
                            Player p = bySlot.get(slot);
                            if (p == null) {
                                p = new Player();
                                p.slot = slot;
                                p.name = "P" + (slot + 1);
                            }
                            p.score = sc;
                            p.finished = true;
                            ranking.add(p);
                        } catch (Exception ignored) {}
                    }
                }
                if (!ranking.isEmpty()) {
                    result = ranking;
                    racing = false;
                }
                break;
            }
            case "LEAVE": {
                if (!msgRoom.equals(room)) return;
                if (mode == HOST) {
                    synchronized (lock) {
                        roster.remove(senderId);
                    }
                    broadcastRoster();
                    maybeAutoResult();
                } else if (senderId.equals(hostId)) {
                    hostGone = true;
                    racing = false;
                }
                break;
            }
            case "PING": {
                if (mode != HOST || !msgRoom.equals(room)) return;
                synchronized (lock) {
                    Player p = roster.get(senderId);
                    if (p != null) {
                        p.lastSeen = now;
                        p.addr = from;
                        p.port = fromPort;
                    }
                }
                break;
            }
        }
    }

    private Player findByNameLocked(String name) {
        // Clients know roster entries by slot, not id; STATE/FINISH carry
        // the sender name, which is how a client matches them up.
        for (Player p : roster.values()) {
            if (p.name != null && p.name.equals(name) && !p.id.equals(myId)) return p;
        }
        return null;
    }

    private String joinFrom(String[] f, int start) {
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < f.length; i++) {
            if (i > start) sb.append('|');
            sb.append(f[i]);
        }
        return sb.toString();
    }

    private void maybeAutoResult() {
        if (mode != HOST || !racing) return;
        synchronized (lock) {
            if (roster.size() < 2) return;
            for (Player p : roster.values()) {
                if (!p.finished) return;
            }
        }
        endRace();
    }

    private void timerLoop() {
        while (running) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return;
            }
            long now = System.currentTimeMillis();
            if (startResends > 0) {
                sendBroadcast( startMsg);
                startResends--;
            }
            if (mode == HOST && now - lastAnnounce > 1000) {
                lastAnnounce = now;
                announce();
                if (!racing) {
                    // prune silent lobby members
                    boolean changed = false;
                    synchronized (lock) {
                        List<String> drop = new ArrayList<>();
                        for (Player p : roster.values()) {
                            if (!p.id.equals(myId) && now - p.lastSeen > 5000) drop.add(p.id);
                        }
                        for (String id : drop) {
                            roster.remove(id);
                            changed = true;
                        }
                    }
                    broadcastRoster();
                    if (changed) announce();
                }
            }
            if (mode == JOINING && now - lastJoinTry > 1000) sendJoin();
            if (mode == CLIENT && now - lastPing > 1000) {
                lastPing = now;
                if (hostAddr != null) send(hostAddr, hostPort, msg("PING", ""));
            }
            // prune stale rooms
            synchronized (lock) {
                List<String> drop = new ArrayList<>();
                for (Map.Entry<String, RoomInfo> e : rooms.entrySet()) {
                    if (now - e.getValue().lastSeen > 3500) drop.add(e.getKey());
                }
                for (String key : drop) rooms.remove(key);
            }
        }
    }
}
