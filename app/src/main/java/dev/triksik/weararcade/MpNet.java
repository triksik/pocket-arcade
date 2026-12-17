package dev.triksik.weararcade;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.ParcelUuid;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Pocket Arcade multiplayer, protocol PA1 (see PROTOCOL.md).
 * Bluetooth Classic RFCOMM, local only: the host watch listens on an
 * insecure socket (no pairing) and accepts up to 5 clients; clients
 * discover hosts by service UUID and connect. Everyone simulates
 * their own game from a shared seed. UI polls public state each
 * frame; collections are guarded by {@code lock}.
 */
class MpNet {
    static final UUID SERVICE_UUID =
            UUID.fromString("9f3a2c10-7b4e-4d5a-9c1e-706163617263");
    static final int MAX_PLAYERS = 6;
    static final int IDLE = 0, HOST = 1, JOINING = 2, CLIENT = 3;

    static class Player {
        String id, name;
        int slot;
        Conn conn;
        int score, aux;
        boolean alive = true, finished = false;
        long lastSeen;
    }

    static class RoomInfo {
        String room = "", hostName, hostId = "", game = "";
        int count;
        BluetoothDevice device;
        long lastSeen;
    }

    /** One RFCOMM connection (host side: a client; client side: host). */
    static class Conn {
        BluetoothSocket socket;
        OutputStream out;
        String playerId = "";
        volatile boolean open = true;

        synchronized void send(String line) {
            if (!open || out == null) return;
            try {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (Exception e) {
                close();
            }
        }

        void close() {
            open = false;
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        }
    }

    final Object lock = new Object();
    final String myId;
    final String myName;

    volatile int mode = IDLE;
    volatile String room = "";
    volatile String game = "flappy";
    volatile int mySlot = -1;
    volatile boolean roomFull = false;
    volatile boolean hostGone = false;
    volatile String btError = "";

    volatile long pendingStartAt = 0;
    volatile long pendingSeed = 0;
    volatile String pendingGame = "";

    final Map<String, Player> roster = new LinkedHashMap<>();
    final Map<String, RoomInfo> rooms = new LinkedHashMap<>();
    volatile List<Player> result = null;

    private final Context context;
    private BluetoothAdapter adapter;
    private BluetoothServerSocket serverSocket;
    private final List<Conn> clientConns = new ArrayList<>();
    private Conn hostConn;
    private Thread timerThread;
    private volatile boolean running = false;
    private boolean receiverRegistered = false;
    private String hostId = "";
    private long lastAnnounce = 0, lastJoinTry = 0, lastPing = 0;
    private int startResends = 0;
    private String startMsg = "";
    private boolean racing = false;
    private final Random random = new Random();

    MpNet(Context context, String name) {
        this.context = context;
        myId = String.format("%06x", random.nextInt(0xFFFFFF));
        String clean = name == null ? "Watch" : name.replaceAll("[^A-Za-z0-9 ]", "").trim();
        if (clean.isEmpty()) clean = "Watch";
        myName = clean.length() > 12 ? clean.substring(0, 12) : clean;
    }

    // ---------- lifecycle ----------
    synchronized void start() {
        if (adapter == null) {
            try {
                adapter = BluetoothAdapter.getDefaultAdapter();
            } catch (Exception e) {
                adapter = null;
            }
        }
        if (adapter == null) {
            btError = "No Bluetooth on this watch";
            return;
        }
        if (!adapter.isEnabled()) btError = "Bluetooth is off";
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(BluetoothDevice.ACTION_FOUND);
            filter.addAction(BluetoothDevice.ACTION_UUID);
            filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            try {
                context.registerReceiver(discoveryReceiver, filter);
                receiverRegistered = true;
            } catch (Exception ignored) {}
        }
        if (!running) {
            running = true;
            timerThread = new Thread(new Runnable() {
                @Override public void run() { timerLoop(); }
            }, "mp-timer");
            timerThread.setDaemon(true);
            timerThread.start();
        }
    }

    synchronized void stop() {
        leave();
        running = false;
        if (receiverRegistered) {
            try { context.unregisterReceiver(discoveryReceiver); } catch (Exception ignored) {}
            receiverRegistered = false;
        }
    }

    boolean isRunning() {
        return adapter != null && adapter.isEnabled();
    }

    // ---------- discovery (client side) ----------
    private final BroadcastReceiver discoveryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice device =
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null) return;
                ParcelUuid[] uuids = device.getUuids();
                if (uuids != null && hasService(uuids)) {
                    addRoom(device);
                } else {
                    try { device.fetchUuidsWithSdp(); } catch (Exception ignored) {}
                }
            } else if (BluetoothDevice.ACTION_UUID.equals(action)) {
                BluetoothDevice device =
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                ParcelUuid[] uuids = (ParcelUuid[]) intent.getParcelableArrayExtra(
                        BluetoothDevice.EXTRA_UUID);
                if (device != null && uuids != null && hasService(uuids)) {
                    addRoom(device);
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                // keep scanning while the join list is open
                if (mode == IDLE && discovering) startDiscovery();
            }
        }
    };

    private volatile boolean discovering = false;

    private boolean hasService(ParcelUuid[] uuids) {
        for (ParcelUuid u : uuids) {
            if (SERVICE_UUID.equals(u.getUuid())) return true;
        }
        return false;
    }

    private void addRoom(BluetoothDevice device) {
        String name;
        try {
            name = device.getName();
        } catch (SecurityException e) {
            name = null;
        }
        synchronized (lock) {
            RoomInfo info = rooms.get(device.getAddress());
            if (info == null) {
                info = new RoomInfo();
                info.device = device;
                rooms.put(device.getAddress(), info);
            }
            info.hostName = name == null ? "Watch" : name;
            info.lastSeen = System.currentTimeMillis();
        }
    }

    void startDiscovery() {
        start();
        if (adapter == null || !adapter.isEnabled()) return;
        discovering = true;
        synchronized (lock) { rooms.clear(); }
        try {
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            adapter.startDiscovery();
        } catch (SecurityException e) {
            btError = "Bluetooth permission needed";
        }
    }

    void stopDiscovery() {
        discovering = false;
        try {
            if (adapter != null && adapter.isDiscovering()) adapter.cancelDiscovery();
        } catch (Exception ignored) {}
    }

    // ---------- room control ----------
    void hostRoom(String gameChoice) {
        start();
        stopDiscovery();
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
        // Be discoverable while the lobby is open.
        if (context instanceof Activity) {
            try {
                Intent discoverable =
                        new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
                discoverable.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
                ((Activity) context).startActivity(discoverable);
            } catch (Exception ignored) {}
        }
        Thread acceptThread = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "mp-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        try {
            serverSocket = adapter.listenUsingInsecureRfcommWithServiceRecord(
                    "PocketArcade", SERVICE_UUID);
        } catch (Exception e) {
            btError = "Could not open Bluetooth server";
            return;
        }
        while (mode == HOST && serverSocket != null) {
            try {
                BluetoothSocket socket = serverSocket.accept();
                Conn conn = new Conn();
                conn.socket = socket;
                conn.out = socket.getOutputStream();
                synchronized (lock) { clientConns.add(conn); }
                startReader(conn);
            } catch (Exception e) {
                return; // server closed
            }
        }
    }

    void setGame(String gameChoice) {
        game = gameChoice;
        if (mode == HOST) {
            announce();
            broadcastRoster();
        }
    }

    void joinRoom(final RoomInfo info) {
        start();
        stopDiscovery();
        synchronized (lock) {
            mode = JOINING;
            room = "";
            hostId = "";
            mySlot = -1;
            roomFull = false;
            hostGone = false;
            racing = false;
            result = null;
            roster.clear();
        }
        Thread connectThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BluetoothSocket socket =
                            info.device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID);
                    socket.connect();
                    Conn conn = new Conn();
                    conn.socket = socket;
                    conn.out = socket.getOutputStream();
                    hostConn = conn;
                    startReader(conn);
                    sendJoin();
                } catch (Exception e) {
                    btError = "Could not connect";
                    hostGone = true;
                }
            }
        }, "mp-connect");
        connectThread.setDaemon(true);
        connectThread.start();
    }

    void leave() {
        if (mode != IDLE) sendBroadcast(msg("LEAVE", ""));
        synchronized (lock) {
            mode = IDLE;
            room = "";
            mySlot = -1;
            racing = false;
            roster.clear();
            result = null;
        }
        for (Conn c : new ArrayList<>(clientConns)) c.close();
        clientConns.clear();
        if (hostConn != null) hostConn.close();
        hostConn = null;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        serverSocket = null;
        stopDiscovery();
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
            @Override public int compare(Player a, Player b) {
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
        for (int i = 0; i < 3; i++) sendBroadcast(m);
        result = ranking;
    }

    void sendState(int score, boolean alive, int aux) {
        updateSelf(score, alive, aux, false);
        sendBroadcast(msg("STATE", score + "|" + (alive ? 1 : 0) + "|" + aux));
    }

    void sendFinish(int score) {
        updateSelf(score, false, 0, true);
        String m = msg("FINISH", String.valueOf(score));
        for (int i = 0; i < 3; i++) sendBroadcast(m);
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
        synchronized (lock) { return rosterListLocked(); }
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

    List<RoomInfo> roomList() {
        synchronized (lock) {
            return new ArrayList<>(rooms.values());
        }
    }

    // ---------- wire ----------
    private String msg(String type, String payload) {
        return "PA1|" + type + "|" + room + "|" + myId + "|" + myName + "|" + payload;
    }

    /** Host: to every client. Client: to the host (host relays). */
    private void sendBroadcast(String text) {
        if (mode == HOST) {
            List<Conn> conns;
            synchronized (lock) { conns = new ArrayList<>(clientConns); }
            for (Conn c : conns) c.send(text);
        } else if (hostConn != null) {
            hostConn.send(text);
        }
    }

    private void announce() {
        int count;
        synchronized (lock) { count = roster.size(); }
        sendBroadcast(msg("ANNOUNCE",
                game + "|" + count + "|" + (racing ? "playing" : "lobby")));
    }

    private void broadcastRoster() {
        StringBuilder sb = new StringBuilder(game);
        synchronized (lock) {
            for (Player p : rosterListLocked()) {
                sb.append(';').append(p.slot).append(':').append(p.id).append(':').append(p.name);
            }
        }
        sendBroadcast(msg("ROSTER", sb.toString()));
    }

    private void sendJoin() {
        if (hostConn != null) hostConn.send(msg("JOIN", ""));
        lastJoinTry = System.currentTimeMillis();
    }

    private void startReader(final Conn conn) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BufferedReader in = new BufferedReader(new InputStreamReader(
                            conn.socket.getInputStream(), StandardCharsets.UTF_8));
                    String line;
                    while (conn.open && (line = in.readLine()) != null) {
                        handle(line.trim(), conn);
                    }
                } catch (Exception ignored) {
                }
                onConnClosed(conn);
            }
        }, "mp-rx");
        reader.setDaemon(true);
        reader.start();
    }

    private void onConnClosed(Conn conn) {
        conn.open = false;
        if (mode == HOST) {
            boolean changed = false;
            synchronized (lock) {
                clientConns.remove(conn);
                if (!conn.playerId.isEmpty() && roster.remove(conn.playerId) != null) {
                    changed = true;
                }
            }
            if (changed) {
                broadcastRoster();
                maybeAutoResult();
            }
        } else if (conn == hostConn && mode != IDLE) {
            hostGone = true;
            racing = false;
        }
    }

    private void handle(String text, Conn from) {
        String[] f = text.split("\\|", -1);
        if (f.length < 6 || !"PA1".equals(f[0])) return;
        String type = f[1], msgRoom = f[2], senderId = f[3], senderName = f[4];
        if (senderId.equals(myId)) return;
        long now = System.currentTimeMillis();

        switch (type) {
            case "ANNOUNCE": {
                if (f.length >= 7 && (mode == CLIENT && msgRoom.equals(room)
                        || mode == JOINING)) {
                    // Joining client learns the room code from ANNOUNCE.
                    room = msgRoom;
                    hostId = senderId;
                    game = f[5];
                    if (mode == JOINING) sendJoin();
                }
                break;
            }
            case "JOIN": {
                if (mode != HOST) return;
                synchronized (lock) {
                    Player existing = roster.get(senderId);
                    if (existing != null) {
                        existing.conn = from;
                        existing.lastSeen = now;
                        from.playerId = senderId;
                        from.send(msg("WELCOME", existing.slot + "|" + game));
                        return;
                    }
                    if (roster.size() >= MAX_PLAYERS) {
                        from.send(msg("FULL", ""));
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
                    p.conn = from;
                    p.lastSeen = now;
                    roster.put(senderId, p);
                    from.playerId = senderId;
                    from.send(msg("WELCOME", slot + "|" + game));
                }
                broadcastRoster();
                announce();
                break;
            }
            case "WELCOME": {
                if (mode != JOINING) return;
                room = msgRoom;
                hostId = senderId;
                try { mySlot = Integer.parseInt(f[5]); } catch (Exception ignored) {}
                if (f.length > 6) game = f[6];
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
                if (mode == JOINING) roomFull = true;
                break;
            }
            case "ROSTER": {
                if (mode != CLIENT || !msgRoom.equals(room)) return;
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
                if (pendingStartAt > now) return;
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
                    if (p != null) {
                        try {
                            p.score = Integer.parseInt(f[5]);
                            p.alive = "1".equals(f[6]);
                            p.aux = Integer.parseInt(f[7]);
                        } catch (Exception ignored) {}
                        p.lastSeen = now;
                    }
                }
                if (mode == HOST && !relayed) sendBroadcast(text + "|r");
                break;
            }
            case "FINISH": {
                if (!msgRoom.equals(room) || f.length < 6) return;
                boolean relayed = f.length > 6 && "r".equals(f[6]);
                synchronized (lock) {
                    Player p = roster.get(senderId);
                    if (p != null) {
                        try { p.score = Integer.parseInt(f[5]); } catch (Exception ignored) {}
                        p.alive = false;
                        p.finished = true;
                        p.lastSeen = now;
                    }
                }
                if (mode == HOST && !relayed) sendBroadcast(text + "|r");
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
                    synchronized (lock) { roster.remove(senderId); }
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
                    if (p != null) p.lastSeen = now;
                }
                break;
            }
        }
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
                sendBroadcast(startMsg);
                startResends--;
            }
            if (mode == HOST && now - lastAnnounce > 1000) {
                lastAnnounce = now;
                announce();
                if (!racing) {
                    boolean changed = false;
                    synchronized (lock) {
                        List<String> drop = new ArrayList<>();
                        for (Player p : roster.values()) {
                            if (!p.id.equals(myId) && now - p.lastSeen > 8000) drop.add(p.id);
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
                if (hostConn != null) hostConn.send(msg("PING", ""));
            }
        }
    }
}
