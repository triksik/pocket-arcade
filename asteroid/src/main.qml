/*
 * Pocket Arcade for AsteroidOS — Flappy, Snake, Breakout, Tap Rush,
 * single-player and LAN multiplayer (up to 6 watches, Wear OS and
 * AsteroidOS mixed; protocol in ../../PROTOCOL.md).
 *
 * Port of the Wear OS Java version (../../app/.../MainActivity.java):
 * same rules, same constants, same unit space — 100 units across the
 * smaller screen dimension, origin at centre — so one code path fits
 * round and square watches of any size. No model-specific code;
 * scaling is Dims/DeviceSpecs.hasRoundScreen plus the unit space.
 *
 * UI follows the asteroid-launcher design language (same patterns
 * as the browser shell): Application FlatMesh #222222 -> #000000,
 * PageHeader + ListItem list pages over a LayerStack, bare
 * IconButtons, no cards/pills/borders. Games are fullscreen Canvas.
 * Only qml-asteroid properties already used by the browser shell
 * appear here (LayerStack firstPage/push/pop/layers/currentLayer,
 * PageHeader text, ListItem title/iconName/clicked, IconButton
 * iconName/iconColor, FlatMesh centerColor/outerColor/animated,
 * Label text/color/font.pixelSize/elide/horizontalAlignment).
 * Menu icons are asteroid-icons-ion names verified in local files
 * (ios-happy-outline, ios-flame-outline, ios-disc-outline,
 * ios-checkmark-circle-outline, ios-add-circle-outline, ios-log-in,
 * ios-wifi-outline, ios-person-outline, ios-arrow-back,
 * ios-close-circle-outline, ios-star-outline); no game-controller
 * icon exists in the local set, so the desktop icon is a star.
 *
 * Geometry inside the round bezel (unit space, radius 50):
 *  - back button centre (-30,-30) r6  -> 42.4+6 = 48.4 < 50
 *  - leaderboard panel x[-42,-4] y[-24,12] corner 48.4 < 50
 *  - podium/waiting rows |x|<=26, |y|<=24 -> 35.4 < 50
 *  - breakout lives x 12..22, y -42.5 -> 47.9 < 50
 *    (the Java version's x 26..37 lives row clipped on round;
 *    moved in here, same for the back button and snake hint)
 *  - tap-rush timer ring r46 + stroke 0.9 = 46.9 < 50;
 *    targets centre within 34 of origin + r9 = 43 < 50
 * Game fields themselves (snake board, breakout paddle travel,
 * flappy ground) run to the bezel like the Wear OS version;
 * their corners are background, not UI.
 *
 * NOT yet run on hardware and no Qt runtime on the build VM:
 * see ../README.md for what is and is not verified.
 */
import QtQuick
import Qt.labs.settings
import org.asteroid.controls
import org.asteroid.utils
import org.asteroid.arcade

Application {
    id: app
    centerColor: "#222222"
    outerColor: "#000000"

    readonly property bool round: DeviceSpecs.hasRoundScreen
    readonly property var games: [
        { id: "flappy",   name: "Flappy",   icon: "ios-happy-outline" },
        { id: "snake",    name: "Snake",    icon: "ios-flame-outline" },
        { id: "breakout", name: "Breakout", icon: "ios-disc-outline" },
        { id: "tap",      name: "Tap Rush", icon: "ios-checkmark-circle-outline" }
    ]
    // Slot colours 0-5 (slot decides colour, per PROTOCOL.md).
    readonly property var slotColors: ["#FFD54F", "#EF5350", "#42A5F5",
                                       "#66BB6A", "#AB47BC", "#FF9800"]

    Settings {
        id: store
        property int bestFlappy: 0
        property int bestSnake: 0
        property int bestBreakout: 0
        property int bestTap: 0
    }

    function bestFor(game) {
        if (game === "flappy") return store.bestFlappy
        if (game === "snake") return store.bestSnake
        if (game === "breakout") return store.bestBreakout
        return store.bestTap
    }
    function saveBest(game, value) {
        if (value <= bestFor(game)) return
        if (game === "flappy") store.bestFlappy = value
        else if (game === "snake") store.bestSnake = value
        else if (game === "breakout") store.bestBreakout = value
        else store.bestTap = value
    }
    function gameName(game) {
        for (var i = 0; i < games.length; i++)
            if (games[i].id === game) return games[i].name
        return game
    }

    // ---------- identity / network ----------
    property string playerId: ""
    property string myName: "Asteroid"
    property bool netStarted: false
    property string statusMsg: ""

    UdpNet {
        id: net
        onMessageReceived: app.handleMessage(msg, fromAddress)
    }

    function ensureNet() {
        if (netStarted) return true
        netStarted = net.start()
        if (!netStarted)
            statusMsg = qsTr("Wi-Fi network unavailable")
        return netStarted
    }
    function checkIdleNet() {
        if (navStack.length === 0 && !roomActive && netStarted) {
            net.stop()
            netStarted = false
        }
    }

    // ---------- navigation ----------
    // navStack mirrors LayerStack layers so a swipe-right pop
    // (which bypasses our buttons) is detected and treated as
    // "back" — including sending LEAVE from lobby/game.
    property var navStack: []
    property int pendingPops: 0
    readonly property string topPage: navStack.length > 0
                                      ? navStack[navStack.length - 1] : ""

    function pushPage(component, name) {
        navStack = navStack.concat([name])
        stack.push(component)
    }
    function popPage() {
        if (navStack.length === 0) return
        navStack = navStack.slice(0, navStack.length - 1)
        stack.pop(stack.currentLayer)
        checkIdleNet()
    }
    function popToMenu() {
        navStack = []
        pendingPops = stack.layers.length
        if (pendingPops > 0) popTimer.restart()
        else checkIdleNet()
    }
    Timer {
        id: popTimer
        interval: 300
        repeat: true
        onTriggered: {
            if (stack.layers.length > 0) {
                stack.pop(stack.currentLayer)
                app.pendingPops = stack.layers.length
            }
            if (stack.layers.length === 0) {
                stop()
                app.checkIdleNet()
            }
        }
    }
    function onLayersChangedSync() {
        if (stack.layers.length >= navStack.length) return
        // User swiped a layer away.
        var popped = navStack[navStack.length - 1]
        navStack = navStack.slice(0, navStack.length - 1)
        if ((popped === "lobby" || popped === "game") && roomActive) {
            var wasGame = popped === "game"
            leaveRoom()
            // Swiping out of a race also abandons the lobby below.
            if (wasGame && navStack.length > 0) popToMenu()
        }
        if (popped === "game") {
            phase = "idle"
            raceActive = false
        }
        checkIdleNet()
    }

    // ---------- room / race state ----------
    property string role: ""            // "" | "host" | "client"
    property bool roomActive: false
    property string room: ""
    property string roomGame: ""
    property int mySlot: -1
    property string hostPid: ""
    property string hostAddr: ""
    property bool welcomed: false
    property bool hostGone: false
    property var players: []            // {slot,pid,name,addr,lastSeen,score,alive,aux,finished,finishScore}
    property var rooms: []              // discovery {room,game,count,state,hostName,hostAddr,hostPid,lastSeen}
    property var results: []            // podium {slot,name,score}
    property bool raceActive: false
    property double lastRaceSeed: -1
    property string phase: "idle"       // idle|countdown|racing|waiting|podium
    property double countdownEnd: 0

    readonly property bool isHost: role === "host"
    readonly property bool discovering: topPage === "discovery"

    function makePlayerId() {
        var s = ""
        for (var i = 0; i < 6; i++)
            s += "0123456789abcdef".charAt(Math.floor(Math.random() * 16))
        return s
    }
    Component.onCompleted: playerId = makePlayerId()

    // ---------- PA1 protocol ----------
    function sendMsg(type, payload, addr) {
        var line = "PA1|" + type + "|" + room + "|" + playerId + "|"
                 + myName + "|" + (payload || "")
        if (addr) net.sendTo(line, addr)
        else net.sendBroadcast(line)
    }
    function sendMsg3(type, payload) {
        // START/FINISH/RESULT are broadcast x3 per PROTOCOL.md.
        sendMsg(type, payload)
        sendMsg(type, payload)
        sendMsg(type, payload)
    }

    function findPlayer(pid) {
        for (var i = 0; i < players.length; i++)
            if (players[i].pid === pid) return players[i]
        return null
    }
    function touchPlayers() { players = players.slice() }
    function displayName(p) {
        // Name collisions get a #<slot> suffix (PROTOCOL.md).
        for (var i = 0; i < players.length; i++) {
            var q = players[i]
            if (q !== p && q.name === p.name && q.slot >= 0 && p.slot >= 0)
                return p.name + "#" + p.slot
        }
        return p.name
    }
    function sortedPlayers() {
        var list = players.slice()
        list.sort(function (a, b) {
            if (b.score !== a.score) return b.score - a.score
            return a.slot - b.slot
        })
        return list
    }

    function handleMessage(msg, from) {
        var parts = msg.split("|")
        if (parts.length < 5 || parts[0] !== "PA1") return
        var type = parts[1], msgRoom = parts[2], pid = parts[3], name = parts[4]
        var payload = parts.slice(5).join("|")
        if (pid === playerId) return

        if (type === "ANNOUNCE") {
            if (discovering) noteRoom(msgRoom, pid, name, from, parts)
            return
        }
        if (!roomActive || msgRoom !== room) return

        var sender = findPlayer(pid)
        if (sender) { sender.lastSeen = Date.now(); sender.addr = from }

        if (type === "JOIN" && isHost) {
            hostHandleJoin(pid, name, from)
        } else if (type === "WELCOME" && role === "client" && !welcomed) {
            mySlot = parseInt(parts[5])
            roomGame = parts[6] || roomGame
            hostPid = pid
            hostAddr = from
            welcomed = true
            upsertSelf()
        } else if (type === "FULL" && role === "client" && !welcomed) {
            statusMsg = qsTr("Room %1 is full").arg(room)
            roomActive = false
            role = ""
            popPage() // back to discovery
        } else if (type === "ROSTER" && role === "client") {
            applyRoster(payload, pid, from)
        } else if (type === "START" && role === "client") {
            if (!raceActive
                    && (parseInt(parts[6]) >>> 0) !== lastRaceSeed) {
                hostPid = pid
                beginRace(parts[5], parseInt(parts[6]) >>> 0,
                          parseInt(parts[7]) || 3000)
            }
        } else if (type === "STATE") {
            applyState(pid, name, from, parts)
        } else if (type === "FINISH") {
            var p = ensurePlayer(pid, name, from)
            p.finished = true
            p.alive = false
            p.score = parseInt(parts[5]) || 0
            p.finishScore = p.score
            touchPlayers()
            if (isHost && parts[6] !== "r") {
                net.sendBroadcast("PA1|FINISH|" + room + "|" + pid + "|"
                                  + name + "|" + parts[5] + "|r")
            }
            if (isHost) hostCheckAllFinished()
        } else if (type === "RESULT" && role === "client") {
            applyResult(payload)
        } else if (type === "LEAVE") {
            handleLeave(pid)
        }
        // PING: lastSeen already updated above.
    }

    function ensurePlayer(pid, name, addr) {
        var p = findPlayer(pid)
        if (!p) {
            p = { slot: -1, pid: pid, name: name, addr: addr,
                  lastSeen: Date.now(), score: 0, alive: true, aux: 0,
                  finished: false, finishScore: 0 }
            players = players.concat([p])
            // ROSTER carries pids, so this only matters if STATE
            // arrives before the first ROSTER: claim a matching
            // unclaimed slot by name as a fallback.
            for (var i = 0; i < players.length; i++) {
                var q = players[i]
                if (q.pid === "" && q.name === name) {
                    p.slot = q.slot
                    players.splice(i, 1)
                    break
                }
            }
            touchPlayers()
        }
        return p
    }

    function upsertSelf() {
        var me = findPlayer(playerId)
        if (!me) {
            me = { slot: mySlot, pid: playerId, name: myName, addr: "",
                   lastSeen: Date.now(), score: 0, alive: true, aux: 0,
                   finished: false, finishScore: 0 }
            players = players.concat([me])
        }
        me.slot = mySlot
        touchPlayers()
    }

    // ---------- discovery ----------
    function noteRoom(msgRoom, pid, name, from, parts) {
        var entry = null
        for (var i = 0; i < rooms.length; i++) {
            if (rooms[i].room === msgRoom && rooms[i].hostPid === pid)
                entry = rooms[i]
        }
        if (!entry) {
            entry = { room: msgRoom, hostPid: pid }
            rooms = rooms.concat([entry])
        }
        entry.game = parts[5] || ""
        entry.count = parseInt(parts[6]) || 1
        entry.state = parts[7] || "lobby"
        entry.hostName = name
        entry.hostAddr = from
        entry.lastSeen = Date.now()
        rooms = rooms.slice()
    }
    function expireRooms() {
        var now = Date.now()
        var kept = rooms.filter(function (r) { return now - r.lastSeen < 3500 })
        if (kept.length !== rooms.length) rooms = kept
    }

    // ---------- hosting / joining ----------
    function hostRoom(game) {
        if (!ensureNet()) return
        role = "host"
        roomActive = true
        roomGame = game
        room = ("0000" + Math.floor(Math.random() * 10000)).slice(-4)
        mySlot = 0
        hostPid = playerId
        welcomed = true
        hostGone = false
        players = []
        upsertSelf()
        statusMsg = ""
        pushPage(lobbyPage, "lobby")
        hostAnnounce()
    }

    function joinRoom(entry) {
        if (!ensureNet()) return
        role = "client"
        roomActive = true
        room = entry.room
        roomGame = entry.game
        hostPid = entry.hostPid
        hostAddr = entry.hostAddr
        mySlot = -1
        welcomed = false
        hostGone = false
        players = []
        statusMsg = ""
        pushPage(lobbyPage, "lobby")
        sendMsg("JOIN", "", hostAddr)
    }

    function leaveRoom() {
        if (roomActive) sendMsg("LEAVE", "")
        roomActive = false
        role = ""
        room = ""
        roomGame = ""
        mySlot = -1
        welcomed = false
        hostGone = false
        players = []
        raceActive = false
        if (phase !== "idle") phase = "idle"
    }
    function leaveToMenu() {
        leaveRoom()
        popToMenu()
    }

    function hostHandleJoin(pid, name, from) {
        var existing = findPlayer(pid)
        if (existing) { // JOIN retry from someone already in
            sendMsg("WELCOME", existing.slot + "|" + roomGame, from)
            return
        }
        if (raceActive || players.length >= 6) {
            sendMsg("FULL", "", from)
            return
        }
        var used = {}
        for (var i = 0; i < players.length; i++) used[players[i].slot] = true
        var slot = 0
        while (used[slot]) slot++
        players = players.concat([{
            slot: slot, pid: pid, name: name, addr: from,
            lastSeen: Date.now(), score: 0, alive: true, aux: 0,
            finished: false, finishScore: 0
        }])
        sendMsg("WELCOME", slot + "|" + roomGame, from)
        hostBroadcastRoster()
    }

    function hostAnnounce() {
        sendMsg("ANNOUNCE", roomGame + "|" + players.length + "|"
                + (raceActive ? "playing" : "lobby"))
    }
    function hostBroadcastRoster() {
        var sorted = players.slice().sort(function (a, b) { return a.slot - b.slot })
        var entries = []
        for (var i = 0; i < sorted.length; i++)
            entries.push(sorted[i].slot + ":" + sorted[i].pid + ":" + sorted[i].name)
        sendMsg("ROSTER", roomGame + ";" + entries.join(";"))
    }

    function applyRoster(payload, pid, from) {
        hostPid = pid
        hostAddr = from
        var fields = payload.split(";")
        if (fields.length > 0 && fields[0] !== "") roomGame = fields[0]
        var next = []
        for (var i = 1; i < fields.length; i++) {
            var kv = fields[i].split(":")
            if (kv.length < 2) continue
            var slot = parseInt(kv[0])
            // slot:playerId:name (name itself never contains ':')
            var pid2 = kv.length > 2 ? kv[1] : ""
            var name = kv.length > 2 ? kv.slice(2).join(":") : kv.slice(1).join(":")
            // Preserve live state for players we already know.
            var known = null
            for (var j = 0; j < players.length; j++) {
                var q = players[j]
                if ((pid2 !== "" && q.pid === pid2) || q.slot === slot)
                    known = q
            }
            if (slot === mySlot)
                known = findPlayer(playerId) || known
            if (known) {
                known.slot = slot
                if (pid2 !== "") known.pid = pid2
                known.name = name
                next.push(known)
            } else {
                next.push({ slot: slot, pid: pid2, name: name, addr: "",
                            lastSeen: Date.now(), score: 0, alive: true,
                            aux: 0, finished: false, finishScore: 0 })
            }
        }
        players = next
        if (welcomed && !findPlayer(playerId)) upsertSelf()
    }

    function applyState(pid, name, from, parts) {
        var p = ensurePlayer(pid, name, from)
        p.score = parseInt(parts[5]) || 0
        p.alive = parts[6] === "1"
        p.aux = parseInt(parts[7]) || 0
        touchPlayers()
        // Host relays STATE so a client whose broadcast only reached
        // the host still reaches everyone. Relayed copies carry a
        // trailing "|r" field (PROTOCOL.md) so they are never
        // relayed twice.
        if (isHost && raceActive && parts[8] !== "r") {
            net.sendBroadcast("PA1|STATE|" + room + "|" + pid + "|"
                              + name + "|" + parts[5] + "|" + parts[6]
                              + "|" + parts[7] + "|r")
        }
    }

    function handleLeave(pid) {
        if (phase === "podium") {
            players = players.filter(function (p) { return p.pid !== pid })
            return
        }
        if (isHost) {
            players = players.filter(function (p) { return p.pid !== pid })
            if (!raceActive) hostBroadcastRoster()
            else hostCheckAllFinished()
            return
        }
        if (pid === hostPid) {
            hostGone = true
            if (!raceActive) {
                statusMsg = qsTr("Host left the room")
                leaveRoom()
                popToMenu()
            } else if (phase === "waiting") {
                showOwnResult()
            }
            // Mid-race: keep racing locally (PROTOCOL.md); the
            // podium at finish is built from what we know.
        } else {
            players = players.filter(function (p) { return p.pid !== pid })
        }
    }

    // 1 Hz lobby housekeeping: announce/roster, ping/join retry,
    // discovery expiry, dropping silent lobby entries (host).
    Timer {
        interval: 1000
        repeat: true
        running: app.discovering || app.roomActive
        onTriggered: {
            app.expireRooms()
            if (!app.roomActive) return
            if (app.isHost) {
                app.hostAnnounce()
                if (!app.raceActive) {
                    var now = Date.now()
                    app.players = app.players.filter(function (p) {
                        return p.pid === app.playerId
                            || now - p.lastSeen < 5000
                    })
                    app.hostBroadcastRoster()
                }
            } else if (app.role === "client") {
                if (!app.welcomed)
                    app.sendMsg("JOIN", "", app.hostAddr)
                else if (!app.raceActive)
                    app.sendMsg("PING", "", app.hostAddr)
            }
        }
    }

    // ---------- race flow ----------
    function hostStartRace() {
        if (!isHost || raceActive) return
        var seed = (Math.floor(Math.random() * 4294967295) + 1) >>> 0
        sendMsg3("START", roomGame + "|" + seed + "|3000")
        beginRace(roomGame, seed, 3000)
    }

    function beginRace(game, seed, delayMs) {
        mode = "multi"
        currentGame = game
        raceActive = true
        lastRaceSeed = seed
        hostGone = false
        results = []
        for (var i = 0; i < players.length; i++) {
            players[i].score = 0
            players[i].alive = true
            players[i].aux = 0
            players[i].finished = false
            players[i].finishScore = 0
        }
        touchPlayers()
        resetGame(seed)
        phase = "countdown"
        countdownEnd = Date.now() + delayMs
        if (topPage !== "game") pushPage(gamePage, "game")
    }

    function startPlay() {
        phase = "racing"
        state = "play"
        if (currentGame === "flappy") birdVel = -62
        else if (currentGame === "breakout") launchBall()
    }

    function localFinished() {
        saveBest(currentGame, score)
        if (mode !== "multi") return
        var me = findPlayer(playerId)
        if (me) {
            me.finished = true
            me.alive = false
            me.score = score
            me.finishScore = score
            touchPlayers()
        }
        sendMsg3("FINISH", String(score))
        if (hostGone) showOwnResult()
        else phase = "waiting"
        if (isHost) hostCheckAllFinished()
    }

    function hostCheckAllFinished() {
        if (!isHost || !raceActive || phase === "podium") return
        for (var i = 0; i < players.length; i++)
            if (!players[i].finished) return
        hostSendResult()
    }
    function hostSendResult() {
        var ranked = sortedPlayers()
        var entries = []
        results = []
        for (var i = 0; i < ranked.length; i++) {
            entries.push(ranked[i].slot + ":" + ranked[i].score)
            results.push({ slot: ranked[i].slot,
                           name: displayName(ranked[i]),
                           score: ranked[i].score })
        }
        results = results.slice()
        sendMsg3("RESULT", entries.join(";"))
        phase = "podium"
        raceActive = false
    }
    function applyResult(payload) {
        saveBest(currentGame, score)
        var entries = payload.split(";")
        results = []
        for (var i = 0; i < entries.length; i++) {
            if (entries[i] === "") continue
            var kv = entries[i].split(":")
            var slot = parseInt(kv[0])
            var name = qsTr("Player %1").arg(slot + 1)
            for (var j = 0; j < players.length; j++) {
                if (players[j].slot === slot) {
                    name = displayName(players[j])
                    players[j].score = parseInt(kv[1]) || 0
                }
            }
            results.push({ slot: slot, name: name,
                           score: parseInt(kv[1]) || 0 })
        }
        results = results.slice()
        phase = "podium"
        raceActive = false
    }
    function showOwnResult() {
        var ranked = sortedPlayers()
        results = []
        for (var i = 0; i < ranked.length; i++)
            results.push({ slot: ranked[i].slot,
                           name: displayName(ranked[i]),
                           score: ranked[i].score })
        results = results.slice()
        phase = "podium"
        raceActive = false
    }

    // STATE at 8 Hz while racing / waiting for the podium.
    Timer {
        interval: 125
        repeat: true
        running: app.mode === "multi"
                 && (app.phase === "racing" || app.phase === "waiting")
        onTriggered: {
            var aux = 0
            if (app.currentGame === "flappy") aux = Math.round(app.birdY * 10)
            else if (app.currentGame === "snake") aux = app.snake.length
            else if (app.currentGame === "breakout")
                aux = app.lives * 100 + app.bricksLeft()
            app.sendMsg("STATE", app.score + "|"
                        + (app.state === "over" ? "0" : "1") + "|" + aux)
            var me = app.findPlayer(app.playerId)
            if (me) {
                me.score = app.score
                me.alive = app.state !== "over"
                me.aux = aux
                app.touchPlayers()
            }
        }
    }

    // ---------- game state (unit space, mirrors the Java version) ----------
    property string mode: "single"      // single | multi
    property string currentGame: "flappy"
    property string state: "ready"      // ready | play | over
    property int score: 0
    property double overAt: 0
    property real timeSec: 0

    // Shared RNG sequence, pre-generated at race/game start so
    // consumption order cannot drift (PROTOCOL.md). LCG:
    // state = state*1664525 + 1013904223 (uint32), float from top bits.
    property var seq: []
    property int seqIdx: 0
    function makeSeq(seed) {
        var s = (seed >>> 0) || 1
        var out = []
        for (var i = 0; i < 512; i++) {
            s = (Math.imul(s, 1664525) + 1013904223) >>> 0
            out.push((s >>> 8) / 16777216.0)
        }
        seq = out
        seqIdx = 0
    }
    function nextFloat() {
        var v = seq[seqIdx % seq.length]
        seqIdx++
        return v
    }

    function startSingle(game) {
        mode = "single"
        currentGame = game
        phase = "racing"
        resetGame((Math.floor(Math.random() * 4294967295) + 1) >>> 0)
        pushPage(gamePage, "game")
    }

    function resetGame(seed) {
        score = 0
        state = "ready"
        makeSeq(seed)
        if (currentGame === "flappy") resetFlappy()
        else if (currentGame === "snake") resetSnake()
        else if (currentGame === "breakout") resetBreakout()
        else resetTap()
    }

    function gameOver() {
        if (state === "over") return
        state = "over"
        overAt = Date.now()
        localFinished()
    }

    function updateGame(dt) {
        timeSec += dt
        if (phase === "countdown") {
            if (Date.now() >= countdownEnd) startPlay()
            else if (currentGame === "flappy")
                birdY = Math.sin(timeSec * 3.2) * 2.5
            return
        }
        if (phase !== "racing") return
        if (currentGame === "flappy") updateFlappy(dt)
        else if (currentGame === "snake") updateSnake(dt)
        else if (currentGame === "breakout") updateBreakout(dt)
        else updateTap(dt)
    }

    function circleRect(cxu, cyu, r, left, top, right, bottom) {
        var nx = Math.max(left, Math.min(cxu, right))
        var ny = Math.max(top, Math.min(cyu, bottom))
        var dx = cxu - nx, dy = cyu - ny
        return dx * dx + dy * dy < r * r
    }

    // ---------- Flappy ----------
    property real birdY: 0
    property real birdVel: 0
    property var pipes: []              // {x, gapY, scored}
    readonly property real birdX: -18
    readonly property real birdR: 4.2
    readonly property real pipeW: 15
    readonly property real groundY: 44

    function nextGapY() { return -22 + nextFloat() * 44 }
    function flappyGap() { return Math.max(27, 34 - score * 0.35) }
    function resetFlappy() {
        birdY = 0
        birdVel = 0
        pipes = [{ x: 28, gapY: nextGapY(), scored: false },
                 { x: 80, gapY: nextGapY(), scored: false }]
    }
    function flap() {
        if (state === "ready") state = "play"
        if (state === "play") birdVel = -62
    }
    function updateFlappy(dt) {
        if (state === "ready") {
            birdY = Math.sin(timeSec * 3.2) * 2.5
            return
        }
        if (state !== "play") return
        birdVel += 175 * dt
        birdY += birdVel * dt
        if (birdY < -45) { birdY = -45; birdVel = 0 }
        var speed = Math.min(47, 34 + score * 0.45)
        var gap = flappyGap()
        for (var i = 0; i < pipes.length; i++) {
            var pipe = pipes[i]
            pipe.x -= speed * dt
            if (!pipe.scored && pipe.x + pipeW < birdX) {
                pipe.scored = true
                score++
            }
            if (circleRect(birdX, birdY, birdR - 0.5,
                           pipe.x, -60, pipe.x + pipeW, pipe.gapY - gap / 2)
                    || circleRect(birdX, birdY, birdR - 0.5,
                                  pipe.x, pipe.gapY + gap / 2,
                                  pipe.x + pipeW, groundY)) {
                gameOver()
                return
            }
        }
        if (pipes.length > 0 && pipes[0].x + pipeW < -55) {
            pipes.shift()
            pipes.push({ x: pipes[pipes.length - 1].x + 52,
                         gapY: nextGapY(), scored: false })
        }
        if (birdY + birdR >= groundY) {
            birdY = groundY - birdR
            gameOver()
        }
    }

    // ---------- Snake ----------
    readonly property int snakeN: 15
    readonly property real snakeTop: -33
    readonly property real snakeSize: 74
    property var snake: []              // [{x,y}] head first
    property var dirQueue: []
    property var snakeDir: ({ x: 1, y: 0 })
    property var food: ({ x: 11, y: 7 })
    property real snakeAcc: 0

    function resetSnake() {
        snake = [{x:7,y:7},{x:6,y:7},{x:5,y:7},{x:4,y:7}]
        dirQueue = []
        snakeDir = { x: 1, y: 0 }
        snakeAcc = 0
        spawnFood()
    }
    function spawnFood() {
        // One sequence step per food, always: if the seeded cell is
        // under the snake, scan forward for a free cell instead of
        // consuming more sequence (keeps multiplayer in sync).
        var fx = Math.floor(nextFloat() * snakeN)
        var fy = Math.floor(nextFloat() * snakeN)
        for (var n = 0; n < snakeN * snakeN; n++) {
            var idx = (fy * snakeN + fx + n) % (snakeN * snakeN)
            var cx = idx % snakeN, cy = Math.floor(idx / snakeN)
            var onSnake = false
            for (var i = 0; i < snake.length; i++)
                if (snake[i].x === cx && snake[i].y === cy) onSnake = true
            if (!onSnake) { food = { x: cx, y: cy }; return }
        }
    }
    function queueDir(dx, dy) {
        var last = dirQueue.length > 0 ? dirQueue[dirQueue.length - 1]
                                       : snakeDir
        if ((dx === -last.x && dy === -last.y)
                || (dx === last.x && dy === last.y)) return
        if (dirQueue.length < 3) dirQueue.push({ x: dx, y: dy })
        if (state === "ready" && phase === "racing") state = "play"
    }
    function updateSnake(dt) {
        if (state !== "play") return
        snakeAcc += dt
        var interval = Math.max(0.085, 0.165 - score * 0.004)
        while (snakeAcc >= interval && state === "play") {
            snakeAcc -= interval
            stepSnake()
        }
    }
    function stepSnake() {
        if (dirQueue.length > 0) snakeDir = dirQueue.shift()
        var head = snake[0]
        var nx = head.x + snakeDir.x
        var ny = head.y + snakeDir.y
        var eats = nx === food.x && ny === food.y
        if (nx < 0 || ny < 0 || nx >= snakeN || ny >= snakeN) {
            gameOver()
            return
        }
        var checkLen = eats ? snake.length : snake.length - 1
        for (var i = 0; i < checkLen; i++)
            if (snake[i].x === nx && snake[i].y === ny) {
                gameOver()
                return
            }
        snake.unshift({ x: nx, y: ny })
        if (eats) {
            score++
            spawnFood()
        } else {
            snake.pop()
        }
    }

    // ---------- Breakout ----------
    readonly property int brickRows: 4
    readonly property int brickCols: 6
    readonly property real fieldL: -38
    readonly property real fieldR: 38
    readonly property real fieldT: -40
    readonly property real paddleY: 40
    readonly property real paddleW: 26
    readonly property real ballR: 2.1
    property var bricks: []             // flat brickRows*brickCols bool
    property real paddleX: 0
    property real ballX: 0
    property real ballY: 0
    property real ballVX: 0
    property real ballVY: 0
    property int lives: 3
    property int level: 1

    function brickLeft(col) { return -37.5 + col * 12.5 }
    function brickTop(row) { return -34 + row * 6.4 }
    function bricksLeft() {
        var n = 0
        for (var i = 0; i < bricks.length; i++) if (bricks[i]) n++
        return n
    }
    function fillBricks() {
        var b = []
        for (var i = 0; i < brickRows * brickCols; i++) b.push(true)
        bricks = b
    }
    function resetBreakout() {
        lives = 3
        level = 1
        paddleX = 0
        fillBricks()
        resetBall()
    }
    function resetBall() {
        ballX = paddleX
        ballY = paddleY - ballR - 1
        ballVX = 0
        ballVY = 0
        if (phase === "racing") state = "ready"
    }
    function launchBall() {
        var speed = 52 + level * 5
        var angle = -Math.PI / 2 + (nextFloat() - 0.5) * 0.9
        ballVX = Math.cos(angle) * speed
        ballVY = Math.sin(angle) * speed
        state = "play"
    }
    function clampPaddle(ux) {
        return Math.max(fieldL + paddleW / 2,
                        Math.min(fieldR - paddleW / 2, ux))
    }
    function updateBreakout(dt) {
        if (state === "ready") {
            ballX = paddleX
            ballY = paddleY - ballR - 1
            return
        }
        if (state !== "play") return
        var steps = 4
        var sdt = dt / steps
        for (var s = 0; s < steps && state === "play"; s++) {
            ballX += ballVX * sdt
            ballY += ballVY * sdt
            if (ballX < fieldL + ballR) { ballX = fieldL + ballR; ballVX = Math.abs(ballVX) }
            if (ballX > fieldR - ballR) { ballX = fieldR - ballR; ballVX = -Math.abs(ballVX) }
            if (ballY < fieldT + ballR) { ballY = fieldT + ballR; ballVY = Math.abs(ballVY) }

            if (ballVY > 0 && ballY + ballR >= paddleY && ballY < paddleY + 3
                    && Math.abs(ballX - paddleX) <= paddleW / 2 + ballR) {
                var offset = (ballX - paddleX) / (paddleW / 2)
                var speed = Math.sqrt(ballVX * ballVX + ballVY * ballVY)
                var angle = -Math.PI / 2 + offset * 1.05
                ballVX = Math.cos(angle) * speed
                ballVY = Math.sin(angle) * speed
                ballY = paddleY - ballR - 0.1
            }

            var anyLeft = false
            for (var r = 0; r < brickRows; r++) {
                for (var col = 0; col < brickCols; col++) {
                    var idx = r * brickCols + col
                    if (!bricks[idx]) continue
                    anyLeft = true
                    var bl = brickLeft(col), bt = brickTop(r)
                    if (circleRect(ballX, ballY, ballR,
                                   bl, bt, bl + 11.9, bt + 5)) {
                        bricks[idx] = false
                        score += 10
                        var overlapX = Math.min(ballX + ballR - bl,
                                                bl + 11.9 - (ballX - ballR))
                        var overlapY = Math.min(ballY + ballR - bt,
                                                bt + 5 - (ballY - ballR))
                        if (overlapX < overlapY)
                            ballVX = ballX < bl + 5.95 ? -Math.abs(ballVX)
                                                       : Math.abs(ballVX)
                        else
                            ballVY = ballY < bt + 2.5 ? -Math.abs(ballVY)
                                                      : Math.abs(ballVY)
                    }
                }
            }
            if (!anyLeft) {
                level++
                fillBricks()
                resetBall()
                // In a race, clearing a level relaunches immediately;
                // single-player waits for a tap like the Java version.
                if (mode === "multi") launchBall()
                return
            }
            if (ballY > 50) {
                lives--
                if (lives <= 0) gameOver()
                else {
                    resetBall()
                    if (mode === "multi") launchBall()
                }
                return
            }
        }
    }

    // ---------- Tap Rush ----------
    readonly property real tapDuration: 30
    property real tapTimeLeft: 30
    property real targetX: 0
    property real targetY: 0

    function targetR() { return Math.max(5.5, 9 - score * 0.09) }
    function resetTap() {
        tapTimeLeft = tapDuration
        spawnTarget()
    }
    function spawnTarget() {
        var angle = nextFloat() * Math.PI * 2
        var dist = nextFloat() * 30
        targetX = Math.cos(angle) * dist
        targetY = 4 + Math.sin(angle) * dist * 0.92
    }
    function updateTap(dt) {
        if (state !== "play") return
        tapTimeLeft -= dt
        if (tapTimeLeft <= 0) {
            tapTimeLeft = 0
            gameOver()
        }
    }

    // ---------- game input ----------
    property real anchorUX: 0
    property real anchorUY: 0

    function gameTap(ux, uy) {
        // Back button wins over everything in-game.
        if (Math.sqrt((ux + 30) * (ux + 30) + (uy + 30) * (uy + 30)) < 9.5) {
            if (mode === "multi") leaveToMenu()
            else { phase = "idle"; popPage() }
            return
        }
        if (phase === "countdown" || phase === "waiting"
                || phase === "podium") return
        if (currentGame === "flappy") {
            if (state === "over") retrySingle()
            else flap()
        } else if (currentGame === "snake") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
        } else if (currentGame === "breakout") {
            if (state === "over") retrySingle()
            else {
                paddleX = clampPaddle(ux)
                if (state === "ready") launchBall()
            }
        } else { // tap
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else if (Math.sqrt((ux - targetX) * (ux - targetX)
                               + (uy - targetY) * (uy - targetY))
                     <= targetR() + 2.5) {
                score++
                spawnTarget()
            }
        }
    }
    function retrySingle() {
        if (mode !== "single") return
        if (Date.now() - overAt > 600)
            resetGame((Math.floor(Math.random() * 4294967295) + 1) >>> 0)
    }
    function gameDrag(ux, uy) {
        if ((phase !== "racing" && phase !== "countdown") || state === "over") return
        if (currentGame === "breakout") {
            paddleX = clampPaddle(ux)
        } else if (currentGame === "snake") {
            var dx = ux - anchorUX, dy = uy - anchorUY
            if (Math.sqrt(dx * dx + dy * dy) > 7) {
                if (Math.abs(dx) > Math.abs(dy))
                    queueDir(dx > 0 ? 1 : -1, 0)
                else
                    queueDir(0, dy > 0 ? 1 : -1)
                anchorUX = ux
                anchorUY = uy
            }
        }
    }

    // ---------- drawing (Canvas, unit space) ----------
    function drawGame(ctx, w, h) {
        var u = Math.min(w, h) / 100
        var cx = w / 2, cy = h / 2
        function X(x) { return cx + x * u }
        function Y(y) { return cy + y * u }
        function circle(x, y, r, color) {
            ctx.fillStyle = color
            ctx.beginPath()
            ctx.arc(X(x), Y(y), r * u, 0, Math.PI * 2)
            ctx.fill()
        }
        function rr(l, t, r, b, rad, color) {
            ctx.fillStyle = color
            ctx.beginPath()
            ctx.moveTo(X(l + rad), Y(t))
            ctx.lineTo(X(r - rad), Y(t))
            ctx.arcTo(X(r), Y(t), X(r), Y(t + rad), rad * u)
            ctx.lineTo(X(r), Y(b - rad))
            ctx.arcTo(X(r), Y(b), X(r - rad), Y(b), rad * u)
            ctx.lineTo(X(l + rad), Y(b))
            ctx.arcTo(X(l), Y(b), X(l), Y(b - rad), rad * u)
            ctx.lineTo(X(l), Y(t + rad))
            ctx.arcTo(X(l), Y(t), X(l + rad), Y(t), rad * u)
            ctx.closePath()
            ctx.fill()
        }
        function rect(l, t, r, b, color) {
            ctx.fillStyle = color
            ctx.fillRect(X(l), Y(t), (r - l) * u, (b - t) * u)
        }
        function text(s, x, y, size, color, align, bold) {
            ctx.fillStyle = color
            ctx.font = (bold ? "bold " : "") + (size * u) + "px sans-serif"
            ctx.textAlign = align
            ctx.textBaseline = "alphabetic"
            ctx.fillText(s, X(x), Y(y))
        }
        function bird(x, y, r, color, alpha, tilt) {
            ctx.save()
            ctx.globalAlpha = alpha
            ctx.translate(X(x), Y(y))
            ctx.rotate(tilt * Math.PI / 180)
            ctx.fillStyle = color
            ctx.beginPath()
            ctx.arc(0, 0, r * u, 0, Math.PI * 2)
            ctx.fill()
            ctx.fillStyle = "#FFF3C4"
            ctx.beginPath()
            ctx.arc(0.8 * u * r / 4.2, 1.6 * u * r / 4.2,
                    2.6 * u * r / 4.2, 0, Math.PI * 2)
            ctx.fill()
            ctx.fillStyle = "#FFB300"
            var wingY = Math.sin(timeSec * 18) * 0.9 * r / 4.2
            ctx.beginPath()
            ctx.arc(-1.4 * u * r / 4.2, (0.7 + wingY) * u * r / 4.2,
                    1.9 * u * r / 4.2, 0, Math.PI * 2)
            ctx.fill()
            ctx.fillStyle = "#FFFFFF"
            ctx.beginPath()
            ctx.arc(1.9 * u * r / 4.2, -1.5 * u * r / 4.2,
                    1.5 * u * r / 4.2, 0, Math.PI * 2)
            ctx.fill()
            ctx.fillStyle = "#000000"
            ctx.beginPath()
            ctx.arc(2.4 * u * r / 4.2, -1.5 * u * r / 4.2,
                    0.75 * u * r / 4.2, 0, Math.PI * 2)
            ctx.fill()
            ctx.fillStyle = "#FF8F00"
            ctx.beginPath()
            ctx.arc(4.4 * u * r / 4.2, 0.6 * u * r / 4.2,
                    1.4 * u * r / 4.2, 0, Math.PI * 2)
            ctx.fill()
            ctx.restore()
        }
        function ownColor() {
            return mode === "multi" && mySlot >= 0
                   ? slotColors[mySlot] : "#FFD54F"
        }

        if (currentGame === "flappy") {
            ctx.fillStyle = "#4EC0CA"
            ctx.fillRect(0, 0, w, h)
            for (var ci = 0; ci < 4; ci++) {
                var cloudX = 55 - ((timeSec * 4 + ci * 31) % 115)
                var cloudY = -36 + ci * 9
                circle(cloudX, cloudY, 4.5, "rgba(255,255,255,0.8)")
                circle(cloudX + 4.5, cloudY + 0.8, 3.4, "rgba(255,255,255,0.8)")
                circle(cloudX - 4.5, cloudY + 0.8, 3.2, "rgba(255,255,255,0.8)")
            }
            var gap = flappyGap()
            for (var pi = 0; pi < pipes.length; pi++) {
                var pipe = pipes[pi]
                // top pipe + cap, bottom pipe + cap
                rect(pipe.x, -55, pipe.x + pipeW, pipe.gapY - gap / 2, "#5DBB2E")
                rect(pipe.x + 1.6, -55, pipe.x + 4.6, pipe.gapY - gap / 2, "#74D63E")
                rr(pipe.x - 1.2, pipe.gapY - gap / 2 - 5,
                   pipe.x + pipeW + 1.2, pipe.gapY - gap / 2, 1, "#4DA324")
                rect(pipe.x, pipe.gapY + gap / 2, pipe.x + pipeW, groundY, "#5DBB2E")
                rect(pipe.x + 1.6, pipe.gapY + gap / 2, pipe.x + 4.6, groundY, "#74D63E")
                rr(pipe.x - 1.2, pipe.gapY + gap / 2,
                   pipe.x + pipeW + 1.2, pipe.gapY + gap / 2 + 5, 1, "#4DA324")
            }
            ctx.fillStyle = "#DED895"
            ctx.fillRect(0, Y(groundY), w, h - Y(groundY))
            ctx.fillStyle = "#74BF2E"
            ctx.fillRect(0, Y(groundY), w, 2.2 * u)
            // Ghost birds: other racers, translucent, slot-coloured,
            // staggered x so they don't hide under your own bird.
            if (mode === "multi") {
                for (var gi = 0; gi < players.length; gi++) {
                    var gp = players[gi]
                    if (gp.pid === playerId || !gp.alive || gp.slot < 0)
                        continue
                    bird(-30 + gp.slot * 2.5, gp.aux / 10, 3.4,
                         slotColors[gp.slot], 0.45, 0)
                }
            }
            var tilt = state === "play"
                       ? Math.max(-28, Math.min(72, birdVel * 0.55)) : 0
            bird(birdX, birdY, birdR, ownColor(), 1, tilt)
            text(String(score), 0, -34, 11, "#FFFFFF", "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Tap to flap"), 0, 16, 6, "#FFFFFF", "center", true)
        } else if (currentGame === "snake") {
            ctx.fillStyle = "#0E1A0E"
            ctx.fillRect(0, 0, w, h)
            var cell = snakeSize / snakeN
            var left = -snakeSize / 2
            rr(left - 1.5, snakeTop - 1.5, left + snakeSize + 1.5,
               snakeTop + snakeSize + 1.5, 3, "#16281A")
            for (var gy = 0; gy < snakeN; gy++)
                for (var gx = 0; gx < snakeN; gx++)
                    if ((gx + gy) % 2 === 1)
                        rect(left + gx * cell, snakeTop + gy * cell,
                             left + (gx + 1) * cell,
                             snakeTop + (gy + 1) * cell, "#1B3320")
            var fx = left + (food.x + 0.5) * cell
            var fy = snakeTop + (food.y + 0.5) * cell
            var pulse = 1 + Math.sin(timeSec * 6) * 0.12
            circle(fx, fy, cell * 0.38 * pulse, "#EF5350")
            circle(fx - cell * 0.13, fy - cell * 0.15, cell * 0.11, "#FFCDD2")
            for (var si = snake.length - 1; si >= 0; si--) {
                var seg = snake[si]
                var sx = left + seg.x * cell
                var sy = snakeTop + seg.y * cell
                var inset = si === 0 ? 0.25 : 0.45
                var color = si === 0 ? "#9CCC65"
                            : (si % 2 === 0 ? "#689F38" : "#558B2F")
                if (si === 0 && mode === "multi" && mySlot >= 0)
                    color = slotColors[mySlot]
                rr(sx + inset, sy + inset, sx + cell - inset,
                   sy + cell - inset, 1.6, color)
                if (si === 0) {
                    var ex = sx + cell / 2 + snakeDir.x * cell * 0.16
                    var ey = sy + cell / 2 + snakeDir.y * cell * 0.16
                    var px = snakeDir.y * cell * 0.2
                    var py = snakeDir.x * cell * 0.2
                    circle(ex + px, ey + py, 0.62, "#FFFFFF")
                    circle(ex - px, ey - py, 0.62, "#FFFFFF")
                    circle(ex + px + snakeDir.x * 0.3,
                           ey + py + snakeDir.y * 0.3, 0.32, "#000000")
                    circle(ex - px + snakeDir.x * 0.3,
                           ey - py + snakeDir.y * 0.3, 0.32, "#000000")
                }
            }
            text(String(score), 0, -37, 7.5, "#FFFFFF", "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Swipe to steer"), 0, 44.5, 4.6, "#A5D6A7",
                     "center", false)
        } else if (currentGame === "breakout") {
            ctx.fillStyle = "#0D0D1A"
            ctx.fillRect(0, 0, w, h)
            var rowColors = ["#EF5350", "#FF9800", "#FFCA28", "#66BB6A"]
            for (var r = 0; r < brickRows; r++)
                for (var col = 0; col < brickCols; col++) {
                    if (!bricks[r * brickCols + col]) continue
                    var bl = brickLeft(col), bt = brickTop(r)
                    rr(bl, bt, bl + 11.9, bt + 5, 1.2, rowColors[r])
                }
            rr(paddleX - paddleW / 2, paddleY, paddleX + paddleW / 2,
               paddleY + 3.2, 1.6,
               mode === "multi" && mySlot >= 0 ? slotColors[mySlot]
                                               : "#42A5F5")
            circle(ballX, ballY, ballR, "#FFFFFF")
            text(String(score), 0, -43, 6, "#FFFFFF", "center", true)
            for (var li = 0; li < lives; li++)
                circle(12 + li * 5, -42.5, 1.9, "#EF5350")
            if (level > 1)
                text("Lv " + level, -24, -43, 4.6, "#9E9EB8", "center", false)
            if (state === "ready" && mode === "single")
                text(qsTr("Drag to move · tap to launch"), 0, 18, 4.8,
                     "#B0B0C8", "center", false)
        } else { // tap rush
            ctx.fillStyle = "#160B12"
            ctx.fillRect(0, 0, w, h)
            ctx.lineWidth = 1.8 * u
            ctx.strokeStyle = "#33202A"
            ctx.beginPath()
            ctx.arc(cx, cy, 46 * u, 0, Math.PI * 2)
            ctx.stroke()
            ctx.strokeStyle = tapTimeLeft < 6 ? "#EF5350" : "#EC407A"
            ctx.beginPath()
            ctx.arc(cx, cy, 46 * u, -Math.PI / 2,
                    -Math.PI / 2 - Math.PI * 2 * tapTimeLeft / tapDuration,
                    true)
            ctx.stroke()
            if (state !== "over") {
                var tr = targetR() * (1 + Math.sin(timeSec * 7) * 0.07)
                circle(targetX, targetY, tr, "#EF5350")
                circle(targetX, targetY, tr * 0.66, "#FFFFFF")
                circle(targetX, targetY, tr * 0.34, "#EF5350")
            }
            text(String(score), 0, -35, 10, "#FFFFFF", "center", true)
            if (state === "ready" && mode === "single") {
                text(qsTr("Tap the targets!"), 0, 40, 5.5, "#F8BBD0",
                     "center", true)
                text(qsTr("30 seconds · tap to start"), 0, 46.5, 4.2,
                     "#B08A9A", "center", false)
            }
        }

        // Live leaderboard (multiplayer): panel x[-42,-4], rows
        // 5.5 units tall, max 6 -> y[-24,11]; corner 48.4 < 50.
        if (mode === "multi" && (phase === "racing" || phase === "countdown")) {
            var board = sortedPlayers()
            rr(-42, -24, -4, -21 + board.length * 5.5, 3,
               "rgba(0,0,0,0.45)")
            for (var bi = 0; bi < board.length; bi++) {
                var bp = board[bi]
                var by = -19.5 + bi * 5.5
                if (bp.slot >= 0)
                    circle(-38.5, by - 1.4, 1.6, slotColors[bp.slot])
                text(displayName(bp).substring(0, 9), -35.5, by, 4.2,
                     bp.pid === playerId ? "#FFD54F" : "#FFFFFF",
                     "left", bp.pid === playerId)
                text(String(bp.score), -6, by, 4.2, "#FFFFFF",
                     "right", true)
            }
        }

        // Back button: centre (-30,-30) r6 -> 48.4 < 50.
        circle(-30, -30, 6, "rgba(0,0,0,0.4)")
        text("‹", -30, -27.4, 8.5, "#FFFFFF", "center", true)

        if (phase === "countdown") {
            var remain = Math.max(0, countdownEnd - Date.now())
            var n = Math.ceil(remain / 1000)
            ctx.fillStyle = "rgba(0,0,0,0.35)"
            ctx.fillRect(0, 0, w, h)
            text(gameName(currentGame), 0, -16, 7, "#FFFFFF", "center", true)
            text(n > 0 ? String(n) : qsTr("Go!"), 0, 8, 20, "#FFD54F",
                 "center", true)
            text(qsTr("Room %1 · %2 players").arg(room).arg(players.length),
                 0, 20, 4.6, "#D0D0E0", "center", false)
        } else if (phase === "waiting") {
            ctx.fillStyle = "rgba(0,0,0,0.55)"
            ctx.fillRect(0, 0, w, h)
            text(qsTr("Waiting…"), 0, -26, 7, "#FFFFFF", "center", true)
            text(qsTr("You scored %1").arg(score), 0, -18, 5, "#FFD54F",
                 "center", true)
            drawStandings(text, circle, -8)
        } else if (phase === "podium") {
            ctx.fillStyle = "rgba(0,0,0,0.65)"
            ctx.fillRect(0, 0, w, h)
            text(qsTr("Results"), 0, -30, 8, "#FFFFFF", "center", true)
            for (var ri = 0; ri < results.length; ri++) {
                var res = results[ri]
                var ry = -18 + ri * 8
                if (res.slot >= 0)
                    circle(-26, ry - 1.8, 2.2, slotColors[res.slot])
                text((ri + 1) + ". " + res.name.substring(0, 12), -21, ry,
                     5.2, ri === 0 ? "#FFD54F" : "#FFFFFF", "left",
                     ri === 0)
                text(String(res.score), 26, ry, 5.2, "#FFFFFF",
                     "right", true)
            }
        } else if (mode === "single" && state === "over") {
            ctx.fillStyle = "rgba(0,0,0,0.67)"
            ctx.fillRect(0, 0, w, h)
            rr(-32, -20, 32, 20, 6, "#1C1C28")
            text(currentGame === "tap" ? qsTr("Time!") : qsTr("Game over"),
                 0, -11, 8, "#FFFFFF", "center", true)
            text(String(score), 0, 2, 13, "#FFD54F", "center", true)
            text(qsTr("Best %1").arg(Math.max(bestFor(currentGame), score)),
                 0, 9.5, 5, "#B0B0C0", "center", false)
            text(qsTr("tap to retry"), 0, 16.5, 4.6, "#8E8EA8",
                 "center", false)
        }
    }
    function drawStandings(text, circle, startY) {
        var board = sortedPlayers()
        for (var i = 0; i < board.length; i++) {
            var p = board[i]
            var y = startY + i * 7
            if (p.slot >= 0) circle(-26, y - 1.6, 2, slotColors[p.slot])
            text(displayName(p).substring(0, 12)
                 + (p.finished ? "" : " …"), -21, y, 5,
                 p.pid === playerId ? "#FFD54F" : "#FFFFFF", "left",
                 p.pid === playerId)
            text(String(p.score), 26, y, 5, "#FFFFFF", "right", true)
        }
    }

    // ---------- pages ----------
    LayerStack {
        id: stack
        firstPage: menuPage
        onLayersChanged: app.onLayersChangedSync()
    }

    Component {
        id: menuPage
        Item {
            FlatMesh {
                anchors.fill: parent
                centerColor: "#222222"
                outerColor: "#000000"
                animated: false
            }
            PageHeader {
                text: qsTr("Arcade")
                z: 5
            }
            Flickable {
                anchors.fill: parent
                contentHeight: menuColumn.height
                clip: true
                Column {
                    id: menuColumn
                    width: parent.width
                    Item { width: parent.width; height: parent.width * 0.2 }

                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        elide: Text.ElideRight
                        visible: app.statusMsg !== ""
                        text: app.statusMsg
                    }
                    Repeater {
                        model: app.games
                        delegate: ListItem {
                            title: app.bestFor(modelData.id) > 0
                                   ? modelData.name + " · "
                                     + app.bestFor(modelData.id)
                                   : modelData.name
                            iconName: modelData.icon
                            onClicked: app.startSingle(modelData.id)
                        }
                    }
                    ListItem {
                        title: qsTr("Host game")
                        iconName: "ios-add-circle-outline"
                        onClicked: {
                            app.statusMsg = ""
                            if (app.ensureNet())
                                app.pushPage(hostPickPage, "pick")
                        }
                    }
                    ListItem {
                        title: qsTr("Join game")
                        iconName: "ios-log-in"
                        onClicked: {
                            app.statusMsg = ""
                            app.rooms = []
                            if (app.ensureNet())
                                app.pushPage(discoveryPage, "discovery")
                        }
                    }
                    Item { width: parent.width; height: parent.width * 0.2 }
                }
            }
        }
    }

    Component {
        id: hostPickPage
        Item {
            property var pop
            property int depth: 0
            FlatMesh {
                anchors.fill: parent
                centerColor: "#222222"
                outerColor: "#000000"
                animated: false
            }
            PageHeader {
                text: qsTr("Host")
                z: 5
            }
            Flickable {
                anchors.fill: parent
                contentHeight: pickColumn.height
                clip: true
                Column {
                    id: pickColumn
                    width: parent.width
                    Item { width: parent.width; height: parent.width * 0.2 }
                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        text: qsTr("Pick a game to host")
                    }
                    Repeater {
                        model: app.games
                        delegate: ListItem {
                            title: modelData.name
                            iconName: modelData.icon
                            onClicked: app.hostRoom(modelData.id)
                        }
                    }
                    ListItem {
                        title: qsTr("Back")
                        iconName: "ios-arrow-back"
                        onClicked: app.popPage()
                    }
                    Item { width: parent.width; height: parent.width * 0.2 }
                }
            }
        }
    }

    Component {
        id: discoveryPage
        Item {
            property var pop
            property int depth: 0
            FlatMesh {
                anchors.fill: parent
                centerColor: "#222222"
                outerColor: "#000000"
                animated: false
            }
            PageHeader {
                text: qsTr("Join")
                z: 5
            }
            Flickable {
                anchors.fill: parent
                contentHeight: discoveryColumn.height
                clip: true
                Column {
                    id: discoveryColumn
                    width: parent.width
                    Item { width: parent.width; height: parent.width * 0.2 }
                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        elide: Text.ElideRight
                        visible: app.statusMsg !== ""
                        text: app.statusMsg
                    }
                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        visible: app.rooms.length === 0
                        text: qsTr("Searching for rooms…")
                    }
                    Repeater {
                        model: app.rooms
                        delegate: ListItem {
                            title: modelData.room + " · "
                                   + app.gameName(modelData.game) + " · "
                                   + modelData.count + "/6"
                                   + (modelData.state === "playing"
                                      ? " · " + qsTr("playing") : "")
                            iconName: "ios-wifi-outline"
                            onClicked: {
                                if (modelData.state !== "playing"
                                        && modelData.count < 6)
                                    app.joinRoom(modelData)
                            }
                        }
                    }
                    ListItem {
                        title: qsTr("Back")
                        iconName: "ios-arrow-back"
                        onClicked: app.popPage()
                    }
                    Item { width: parent.width; height: parent.width * 0.2 }
                }
            }
        }
    }

    Component {
        id: lobbyPage
        Item {
            property var pop
            property int depth: 0
            FlatMesh {
                anchors.fill: parent
                centerColor: "#222222"
                outerColor: "#000000"
                animated: false
            }
            PageHeader {
                text: qsTr("Room %1").arg(app.room)
                z: 5
            }
            Flickable {
                anchors.fill: parent
                contentHeight: lobbyColumn.height
                clip: true
                Column {
                    id: lobbyColumn
                    width: parent.width
                    Item { width: parent.width; height: parent.width * 0.2 }
                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        elide: Text.ElideRight
                        text: app.gameName(app.roomGame) + " · "
                              + app.players.length + "/6"
                              + (app.isHost ? "" : app.welcomed
                                 ? "" : " · " + qsTr("joining…"))
                    }
                    Repeater {
                        model: app.players
                        delegate: ListItem {
                            title: app.displayName(modelData)
                                   + (modelData.pid === app.playerId
                                      ? " (" + qsTr("you") + ")" : "")
                                   + (modelData.slot === 0
                                      ? " · " + qsTr("host") : "")
                            iconName: "ios-person-outline"
                        }
                    }
                    ListItem {
                        title: qsTr("Start")
                        iconName: "ios-checkmark-circle-outline"
                        visible: app.isHost && !app.raceActive
                        onClicked: app.hostStartRace()
                    }
                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        visible: !app.isHost && app.welcomed
                        text: qsTr("Waiting for host…")
                    }
                    ListItem {
                        title: qsTr("Leave")
                        iconName: "ios-close-circle-outline"
                        onClicked: app.leaveToMenu()
                    }
                    Item { width: parent.width; height: parent.width * 0.2 }
                }
            }
        }
    }

    Component {
        id: gamePage
        Item {
            property var pop
            property int depth: 0
            property double lastTick: 0

            Canvas {
                id: canvas
                anchors.fill: parent
                onPaint: app.drawGame(getContext("2d"), width, height)
            }
            Timer {
                interval: 16
                repeat: true
                running: app.topPage === "game"
                onTriggered: {
                    var now = Date.now()
                    var dt = parent.lastTick === 0 ? 0.016
                             : Math.min(0.05, (now - parent.lastTick) / 1000)
                    parent.lastTick = now
                    app.updateGame(dt)
                    canvas.requestPaint()
                }
            }
            MouseArea {
                anchors.fill: parent
                onPressed: function (mouse) {
                    var u = Math.min(width, height) / 100
                    var ux = (mouse.x - width / 2) / u
                    var uy = (mouse.y - height / 2) / u
                    app.anchorUX = ux
                    app.anchorUY = uy
                    app.gameTap(ux, uy)
                }
                onPositionChanged: function (mouse) {
                    if (!pressed) return
                    var u = Math.min(width, height) / 100
                    app.gameDrag((mouse.x - width / 2) / u,
                                 (mouse.y - height / 2) / u)
                }
            }
            // Bare bottom IconButton, BluetoothAgent-style: end the
            // race early (host, waiting) or leave the podium.
            Row {
                anchors.horizontalCenter: parent.horizontalCenter
                anchors.bottom: parent.bottom
                anchors.bottomMargin: app.round ? Dims.l(9)
                                                : Dims.iconButtonMargin
                visible: app.phase === "podium"
                         || (app.phase === "waiting" && app.isHost)
                IconButton {
                    width: Dims.l(16)
                    height: width
                    iconName: "ios-checkmark-circle-outline"
                    onClicked: {
                        if (app.phase === "podium") app.leaveToMenu()
                        else app.hostSendResult()
                    }
                }
            }
        }
    }
}
