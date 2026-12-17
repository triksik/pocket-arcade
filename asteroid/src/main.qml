/*
 * Pocket Arcade for AsteroidOS — 18 mini-games (Flappy, Snake,
 * Breakout, Tap Rush, 2048, Simon, Whack-a-Mole, Pong, Star Catch,
 * Mines, Blocks, Asteroids, Reaction, Number Rush, Memory Pairs,
 * Fruit Slice, Stack, Lane Dodge; rules in ../../GAMES.md and
 * ../../GAMES.md),
 * single-player and Bluetooth multiplayer (up to 6 nearby watches,
 * Wear OS and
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
 * Menu icons are asteroid-icons-ion names verified against the
 * local asteroid-icons-ion checkout (ios-people-outline,
 * ios-happy-outline, ios-flame-outline, ios-disc-outline,
 * ios-checkmark-circle-outline, ios-grid-outline,
 * ios-color-palette-outline, ios-paw-outline, ios-circle-outline,
 * ios-star-outline, ios-flag-outline, ios-apps-outline,
 * ios-planet-outline, ios-flash-outline, ios-keypad-outline,
 * ios-copy-outline, ios-cut-outline, ios-albums-outline,
 * ios-car-outline, ios-add-circle-outline, ios-log-in,
 * ios-bluetooth-outline, ios-person-outline, ios-arrow-back,
 * ios-close-circle-outline).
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
 *  - 2048 board corner (-32,-28) 42.5, bottom (32,36) 48.2 < 50
 *  - simon pads corner (-31.5,-28) 42.1, bottom (31.5,35) 47.1
 *  - whack/mines grids corner (-31.5,-26) 40.9, bottom 48.6
 *  - mines flag button x[-13,13] y[39,47] corner 48.7 < 50
 *  - blocks well corner (-25,-38) 45.5, bottom (25,42) 48.9
 *  - numbers board corner (-31,-24) 39.2, bottom (31,38) 49.0
 *  - pairs board corner (-32,-25) 40.6, bottom (32,29) 43.2
 *  - dodge player car x[20,32] y[22,38] corner 49.7 < 50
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
        { id: "flappy",   name: "Flappy",       icon: "ios-happy-outline" },
        { id: "snake",    name: "Snake",        icon: "ios-flame-outline" },
        { id: "breakout", name: "Breakout",     icon: "ios-disc-outline" },
        { id: "tap",      name: "Tap Rush",     icon: "ios-checkmark-circle-outline" },
        { id: "2048",     name: "2048",         icon: "ios-grid-outline" },
        { id: "simon",    name: "Simon",        icon: "ios-color-palette-outline" },
        { id: "whack",    name: "Whack-a-Mole", icon: "ios-paw-outline" },
        { id: "pong",     name: "Pong",         icon: "ios-circle-outline" },
        { id: "catch",    name: "Star Catch",   icon: "ios-star-outline" },
        { id: "mines",    name: "Mines",        icon: "ios-flag-outline" },
        { id: "blocks",   name: "Blocks",       icon: "ios-apps-outline" },
        { id: "asteroids", name: "Asteroids",   icon: "ios-planet-outline" },
        { id: "reaction", name: "Reaction",     icon: "ios-flash-outline" },
        { id: "numbers",  name: "Number Rush",  icon: "ios-keypad-outline" },
        { id: "pairs",    name: "Memory Pairs", icon: "ios-copy-outline" },
        { id: "slice",    name: "Fruit Slice",  icon: "ios-cut-outline" },
        { id: "stack",    name: "Stack",        icon: "ios-albums-outline" },
        { id: "dodge",    name: "Lane Dodge",   icon: "ios-car-outline" }
    ]
    // Games that can be hosted as a multiplayer race (GAMES.md).
    readonly property var raceGames: [
        "flappy", "snake", "breakout", "tap",
        "2048", "simon", "whack", "catch",
        "reaction", "numbers", "pairs", "slice"
    ]
    function isRaceGame(game) { return raceGames.indexOf(game) >= 0 }
    // Slot colours 0-5 (slot decides colour, per PROTOCOL.md).
    readonly property var slotColors: ["#FFD54F", "#EF5350", "#42A5F5",
                                       "#66BB6A", "#AB47BC", "#FF9800"]

    Settings {
        id: store
        property int bestFlappy: 0
        property int bestSnake: 0
        property int bestBreakout: 0
        property int bestTap: 0
        property int best2048: 0
        property int bestSimon: 0
        property int bestWhack: 0
        property int bestPong: 0
        property int bestCatch: 0
        property int bestMines: 0
        property int bestBlocks: 0
        property int bestAsteroids: 0
        property int bestReaction: 0
        property int bestNumbers: 0
        property int bestPairs: 0
        property int bestSlice: 0
        property int bestStack: 0
        property int bestDodge: 0
    }

    function bestFor(game) {
        if (game === "flappy") return store.bestFlappy
        if (game === "snake") return store.bestSnake
        if (game === "breakout") return store.bestBreakout
        if (game === "tap") return store.bestTap
        if (game === "2048") return store.best2048
        if (game === "simon") return store.bestSimon
        if (game === "whack") return store.bestWhack
        if (game === "pong") return store.bestPong
        if (game === "catch") return store.bestCatch
        if (game === "mines") return store.bestMines
        if (game === "blocks") return store.bestBlocks
        if (game === "reaction") return store.bestReaction
        if (game === "numbers") return store.bestNumbers
        if (game === "pairs") return store.bestPairs
        if (game === "slice") return store.bestSlice
        if (game === "stack") return store.bestStack
        if (game === "dodge") return store.bestDodge
        return store.bestAsteroids
    }
    function saveBest(game, value) {
        if (value <= bestFor(game)) return
        if (game === "flappy") store.bestFlappy = value
        else if (game === "snake") store.bestSnake = value
        else if (game === "breakout") store.bestBreakout = value
        else if (game === "tap") store.bestTap = value
        else if (game === "2048") store.best2048 = value
        else if (game === "simon") store.bestSimon = value
        else if (game === "whack") store.bestWhack = value
        else if (game === "pong") store.bestPong = value
        else if (game === "catch") store.bestCatch = value
        else if (game === "mines") store.bestMines = value
        else if (game === "blocks") store.bestBlocks = value
        else if (game === "reaction") store.bestReaction = value
        else if (game === "numbers") store.bestNumbers = value
        else if (game === "pairs") store.bestPairs = value
        else if (game === "slice") store.bestSlice = value
        else if (game === "stack") store.bestStack = value
        else if (game === "dodge") store.bestDodge = value
        else store.bestAsteroids = value
    }
    function gameName(game) {
        for (var i = 0; i < games.length; i++)
            if (games[i].id === game) return games[i].name
        return game
    }

    // ---------- identity / network ----------
    property string playerId: ""
    property string myName: "Asteroid"
    property string statusMsg: ""

    BtNet {
        id: net
        onMessageReceived: app.handleMessage(msg, fromAddress)
        onErrorOccurred: {
            if (!app.roomActive || !app.welcomed)
                app.statusMsg = message
        }
        onClientConnected: {
            // New joiner learns room/game from ANNOUNCE + ROSTER.
            if (app.isHost && app.roomActive) {
                app.hostAnnounce()
                app.hostBroadcastRoster()
            }
        }
        onPeerDisconnected: app.onPeerDisconnected(address)
    }

    function ensureNet() {
        if (!net.available) {
            statusMsg = qsTr("Bluetooth unavailable")
            return false
        }
        return true
    }
    function checkIdleNet() {
        if (navStack.length === 0 && !roomActive)
            net.stop()
    }
    function onPeerDisconnected(address) {
        if (isHost) {
            // Drop the player whose socket went away.
            var gone = null
            for (var i = 0; i < players.length; i++)
                if (players[i].addr === address) gone = players[i]
            if (gone) handleLeave(gone.pid)
        } else if (role === "client" && roomActive) {
            // Host socket closed: same as host LEAVE.
            if (!welcomed) {
                statusMsg = qsTr("Could not connect")
                leaveRoom()
                popPage() // back to discovery
            } else {
                handleLeave(hostPid)
            }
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
        if (popped === "discovery")
            net.stopDiscovery()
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
        // Routing is in BtNet: host writes to all clients, a
        // client writes to the host. addr is kept for call-site
        // symmetry with the protocol logic and ignored.
        var line = "PA1|" + type + "|" + room + "|" + playerId + "|"
                 + myName + "|" + (payload || "")
        net.send(line)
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

        // A joining client does not know the room code until the
        // host's ANNOUNCE/WELCOME/ROSTER arrives over its socket.
        if (role === "client" && roomActive && room === ""
                && (type === "ANNOUNCE" || type === "WELCOME"
                    || type === "ROSTER" || type === "FULL")) {
            room = msgRoom
            hostPid = pid
            hostAddr = from
            if (type === "ANNOUNCE") {
                roomGame = parts[5] || roomGame
                sendMsg("JOIN", "", hostAddr)
                return
            }
        } else if (type === "ANNOUNCE") {
            return // lobby info only; discovery is Bluetooth scan
        }
        // Wear OS clients JOIN before learning the room code.
        if (type === "JOIN" && isHost && msgRoom === "") {
            hostHandleJoin(pid, name, from)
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
            net.stop()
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
                net.send("PA1|FINISH|" + room + "|" + pid + "|"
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

    // ---------- hosting / joining ----------
    function hostRoom(game) {
        if (!ensureNet()) return
        if (!net.host()) return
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
        // entry: {name, address} from Bluetooth discovery. Room
        // code and game arrive via ANNOUNCE/WELCOME (handleMessage).
        if (!ensureNet()) return
        net.stopDiscovery()
        role = "client"
        roomActive = true
        room = ""
        roomGame = ""
        hostPid = ""
        hostAddr = entry.address
        mySlot = -1
        welcomed = false
        hostGone = false
        players = []
        statusMsg = ""
        pushPage(lobbyPage, "lobby")
        net.join(entry.address)
    }

    function leaveRoom() {
        if (roomActive) sendMsg("LEAVE", "")
        net.stop()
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
        // Host relays STATE so every client sees everyone else. Relayed copies carry a
        // trailing "|r" field (PROTOCOL.md) so they are never
        // relayed twice.
        if (isHost && raceActive && parts[8] !== "r") {
            net.send("PA1|STATE|" + room + "|" + pid + "|"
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
    // dropping silent lobby entries (host).
    Timer {
        interval: 1000
        repeat: true
        running: app.roomActive
        onTriggered: {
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
                if (!app.welcomed && app.room !== "")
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
        else if (currentGame === "simon") simonNextRound()
        else if (currentGame === "reaction") startReactionRound()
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
            else if (app.currentGame === "reaction") aux = app.reactRound
            else if (app.currentGame === "numbers") aux = app.numNext
            else if (app.currentGame === "pairs") aux = app.pairFound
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

    // Shared RNG (PROTOCOL.md / GAMES.md): LCG
    // state = state*1664525 + 1013904223 (uint32), float from top
    // bits. Generated on demand from the seed; every game consumes
    // from the start in its documented order, identically on both
    // platforms, so races stay in sync without exchanging inputs.
    property double rngState: 1
    function makeSeq(seed) {
        rngState = (seed >>> 0) || 1
    }
    function nextFloat() {
        rngState = (Math.imul(rngState, 1664525) + 1013904223) >>> 0
        return (rngState >>> 8) / 16777216.0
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
        else if (currentGame === "tap") resetTap()
        else if (currentGame === "2048") reset2048()
        else if (currentGame === "simon") resetSimon()
        else if (currentGame === "whack") resetWhack()
        else if (currentGame === "pong") resetPong()
        else if (currentGame === "catch") resetCatch()
        else if (currentGame === "mines") resetMines()
        else if (currentGame === "blocks") resetBlocks()
        else if (currentGame === "reaction") resetReaction()
        else if (currentGame === "numbers") resetNumbers()
        else if (currentGame === "pairs") resetPairs()
        else if (currentGame === "slice") resetSlice()
        else if (currentGame === "stack") resetStack()
        else if (currentGame === "dodge") resetDodge()
        else resetAsteroids()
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
        else if (currentGame === "tap") updateTap(dt)
        else if (currentGame === "2048") update2048(dt)
        else if (currentGame === "simon") updateSimon(dt)
        else if (currentGame === "whack") updateWhack(dt)
        else if (currentGame === "pong") updatePong(dt)
        else if (currentGame === "catch") updateCatch(dt)
        else if (currentGame === "blocks") updateBlocks(dt)
        else if (currentGame === "asteroids") updateAsteroids(dt)
        else if (currentGame === "reaction") updateReaction(dt)
        else if (currentGame === "numbers") updateNumbers(dt)
        else if (currentGame === "pairs") updatePairs(dt)
        else if (currentGame === "slice") updateSlice(dt)
        else if (currentGame === "stack") updateStack(dt)
        else if (currentGame === "dodge") updateDodge(dt)
        // mines is turn-based: no update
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

    // ---------- 2048 ----------
    // Board 4x4, cell 16, origin (-32,-28): corner dist 48.2 < 50.
    property var grid2048: []
    property real time2048: 90
    readonly property real g2048Left: -32
    readonly property real g2048Top: -28
    readonly property real g2048Cell: 16

    function reset2048() {
        grid2048 = [0,0,0,0, 0,0,0,0, 0,0,0,0, 0,0,0,0]
        time2048 = 90
        spawn2048()
        spawn2048()
    }
    function spawn2048() {
        // Seeding order (GAMES.md): cell float, then value float.
        var empty = []
        for (var i = 0; i < 16; i++)
            if (grid2048[i] === 0) empty.push(i)
        if (empty.length === 0) return
        var idx = empty[Math.floor(nextFloat() * empty.length)
                        % empty.length]
        grid2048[idx] = nextFloat() < 0.9 ? 2 : 4
    }
    function slideLine(line) {
        // Returns {line, gained} after slide+merge (merge once).
        var vals = []
        var i
        for (i = 0; i < 4; i++)
            if (line[i] !== 0) vals.push(line[i])
        var out = []
        var gained = 0
        for (i = 0; i < vals.length; i++) {
            if (i + 1 < vals.length && vals[i] === vals[i + 1]) {
                out.push(vals[i] * 2)
                gained += vals[i] * 2
                i++
            } else {
                out.push(vals[i])
            }
        }
        while (out.length < 4) out.push(0)
        return { line: out, gained: gained }
    }
    function move2048(dx, dy) {
        if (state !== "play") return
        var changed = false
        var gained = 0
        var next = grid2048.slice()
        for (var n = 0; n < 4; n++) {
            var line = []
            var coords = []
            for (var k = 0; k < 4; k++) {
                var x, y
                if (dx === -1)      { x = k;     y = n }
                else if (dx === 1)  { x = 3 - k; y = n }
                else if (dy === -1) { x = n;     y = k }
                else                { x = n;     y = 3 - k }
                coords.push(y * 4 + x)
                line.push(grid2048[y * 4 + x])
            }
            var res = slideLine(line)
            gained += res.gained
            for (var m = 0; m < 4; m++) {
                if (next[coords[m]] !== res.line[m]) changed = true
                next[coords[m]] = res.line[m]
            }
        }
        if (!changed) return
        grid2048 = next
        score += gained
        spawn2048()
        if (!canMove2048()) gameOver()
    }
    function canMove2048() {
        for (var y = 0; y < 4; y++)
            for (var x = 0; x < 4; x++) {
                var v = grid2048[y * 4 + x]
                if (v === 0) return true
                if (x < 3 && grid2048[y * 4 + x + 1] === v) return true
                if (y < 3 && grid2048[(y + 1) * 4 + x] === v) return true
            }
        return false
    }
    function update2048(dt) {
        if (state !== "play" || mode !== "multi") return
        time2048 -= dt
        if (time2048 <= 0) {
            time2048 = 0
            gameOver()
        }
    }

    // ---------- Simon ----------
    // Pads 2x2, 30x30 + 3 gap, origin (-31.5,-28): corner 47 < 50.
    property var simonSeq: []
    property int simonInput: 0
    property string simonPhase: "idle"  // show | input | pause
    property int simonShowIdx: 0
    property real simonTimer: 0
    property int simonFlash: -1
    property real simonFlashTimer: 0
    readonly property var simonColors: ["#66BB6A", "#EF5350",
                                        "#FFCA28", "#42A5F5"]

    function resetSimon() {
        simonSeq = []
        simonInput = 0
        simonPhase = "idle"
        simonFlash = -1
        simonTimer = 0
    }
    function simonNextRound() {
        // Seeding order: one float per sequence step.
        simonSeq.push(Math.floor(nextFloat() * 4) % 4)
        simonInput = 0
        simonPhase = "show"
        simonShowIdx = 0
        simonTimer = 0.45
        simonFlash = -1
    }
    function updateSimon(dt) {
        if (state !== "play") return
        if (simonFlashTimer > 0) {
            simonFlashTimer -= dt
            if (simonFlashTimer <= 0 && simonPhase !== "show")
                simonFlash = -1
        }
        if (simonPhase === "show") {
            simonTimer -= dt
            if (simonTimer <= 0) {
                if (simonShowIdx < simonSeq.length) {
                    simonFlash = simonSeq[simonShowIdx]
                    simonShowIdx++
                    simonTimer = 0.55
                } else {
                    simonFlash = -1
                    simonPhase = "input"
                    simonInput = 0
                }
            } else if (simonTimer < 0.2) {
                simonFlash = -1
            }
        } else if (simonPhase === "pause") {
            simonTimer -= dt
            if (simonTimer <= 0) simonNextRound()
        }
    }
    function simonTap(pad) {
        if (state !== "play" || simonPhase !== "input") return
        simonFlash = pad
        simonFlashTimer = 0.3
        if (pad !== simonSeq[simonInput]) {
            gameOver()
            return
        }
        simonInput++
        if (simonInput >= simonSeq.length) {
            score = simonSeq.length
            simonPhase = "pause"
            simonTimer = 0.7
        }
    }
    function simonPadAt(ux, uy) {
        // Returns pad 0..3 or -1. Pads: x[-31.5,-1.5]/[1.5,31.5],
        // y[-28,2]/[5,35].
        var col = ux < -1.5 ? 0 : (ux > 1.5 ? 1 : -1)
        var row = uy < 2 ? 0 : (uy > 5 ? 1 : -1)
        if (col < 0 || row < 0) return -1
        if (ux < -31.5 || ux > 31.5 || uy < -28 || uy > 35) return -1
        return row * 2 + col
    }

    // ---------- Whack-a-Mole ----------
    // Holes 3x3, cell 21, origin (-31.5,-26): corner 48.6 < 50.
    property int moleHole: -1
    property bool moleUp: false
    property real moleTimer: 0
    property real whackTimeLeft: 30

    function resetWhack() {
        whackTimeLeft = 30
        spawnMole()
    }
    function moleWindow() {
        var elapsed = 30 - whackTimeLeft
        return Math.max(0.45, 0.9 - 0.45 * elapsed / 30)
    }
    function spawnMole() {
        // Seeding order: one float per mole.
        moleHole = Math.floor(nextFloat() * 9) % 9
        moleUp = true
        moleTimer = moleWindow()
    }
    function updateWhack(dt) {
        if (state !== "play") return
        whackTimeLeft -= dt
        if (whackTimeLeft <= 0) {
            whackTimeLeft = 0
            moleUp = false
            gameOver()
            return
        }
        moleTimer -= dt
        if (moleTimer <= 0) {
            if (moleUp) {
                moleUp = false
                moleTimer = 0.12
            } else {
                spawnMole()
            }
        }
    }
    function whackTap(ux, uy) {
        if (state !== "play" || !moleUp) return
        var col = Math.floor((ux + 31.5) / 21)
        var row = Math.floor((uy + 26) / 21)
        if (col < 0 || col > 2 || row < 0 || row > 2) return
        if (row * 3 + col === moleHole) {
            score++
            moleUp = false
            moleTimer = 0.12
        }
    }

    // ---------- Pong (single-player vs AI) ----------
    property real pongPlayerX: 0
    property real pongAiX: 0
    property real pongBallX: 0
    property real pongBallY: 0
    property real pongVX: 0
    property real pongVY: 0
    property int pongAiGoals: 0
    property real pongServeTimer: 0
    readonly property real pongPaddleY: 40
    readonly property real pongPaddleW: 24

    function resetPong() {
        pongPlayerX = 0
        pongAiX = 0
        pongAiGoals = 0
        servePong(1)
    }
    function servePong(dir) {
        pongBallX = 0
        pongBallY = 0
        var angle = (nextFloat() - 0.5) * 0.9
        var speed = 52
        pongVX = Math.sin(angle) * speed
        pongVY = Math.cos(angle) * speed * dir
        pongServeTimer = 0.8
    }
    function clampPong(ux) {
        return Math.max(-26, Math.min(26, ux))
    }
    function updatePong(dt) {
        if (state !== "play") return
        // AI: track ball with capped speed + wobble error.
        var aiTarget = pongBallX + Math.sin(timeSec * 1.7) * 6
        var aiSpeed = Math.min(58, 40 + score * 3)
        var dx = aiTarget - pongAiX
        var step = Math.max(-aiSpeed * dt, Math.min(aiSpeed * dt, dx))
        pongAiX = clampPong(pongAiX + step)
        if (pongServeTimer > 0) {
            pongServeTimer -= dt
            return
        }
        var steps = 4
        var sdt = dt / steps
        for (var s = 0; s < steps && state === "play"; s++) {
            pongBallX += pongVX * sdt
            pongBallY += pongVY * sdt
            if (pongBallX < -36) { pongBallX = -36; pongVX = Math.abs(pongVX) }
            if (pongBallX > 36) { pongBallX = 36; pongVX = -Math.abs(pongVX) }
            // player paddle (bottom)
            if (pongVY > 0 && pongBallY >= pongPaddleY - 2
                    && pongBallY < pongPaddleY + 2
                    && Math.abs(pongBallX - pongPlayerX) <= pongPaddleW / 2 + 2) {
                pongBounce(pongPlayerX, -1)
            }
            // AI paddle (top)
            if (pongVY < 0 && pongBallY <= -pongPaddleY + 2
                    && pongBallY > -pongPaddleY - 2
                    && Math.abs(pongBallX - pongAiX) <= pongPaddleW / 2 + 2) {
                pongBounce(pongAiX, 1)
            }
            if (pongBallY > 48) {
                pongAiGoals++
                if (pongAiGoals >= 5) { gameOver(); return }
                servePong(-1)
                return
            }
            if (pongBallY < -48) {
                score++
                if (score >= 5) { gameOver(); return }
                servePong(1)
                return
            }
        }
    }
    function pongBounce(paddleX, dir) {
        var offset = (pongBallX - paddleX) / (pongPaddleW / 2)
        var speed = Math.min(95,
            Math.sqrt(pongVX * pongVX + pongVY * pongVY) * 1.06)
        var angle = offset * 1.0
        pongVX = Math.sin(angle) * speed
        pongVY = Math.cos(angle) * speed * dir
        pongBallY = dir < 0 ? pongPaddleY - 2.1 : -pongPaddleY + 2.1
    }

    // ---------- Star Catch ----------
    property real basketX: 0
    property var drops: []              // {x,y,vy,bomb}
    property real catchTimeLeft: 45
    property real catchSpawnTimer: 0
    property real catchStun: 0
    readonly property real basketY: 40

    function resetCatch() {
        basketX = 0
        drops = []
        catchTimeLeft = 45
        catchSpawnTimer = 0.3
        catchStun = 0
    }
    function spawnDrop() {
        // Seeding order (GAMES.md): x float, then kind float.
        var x = -36 + nextFloat() * 72
        var bomb = nextFloat() < 0.22
        var elapsed = 45 - catchTimeLeft
        drops.push({ x: x, y: -48, vy: 34 + elapsed * 0.55, bomb: bomb })
    }
    function updateCatch(dt) {
        if (state !== "play") return
        catchTimeLeft -= dt
        if (catchTimeLeft <= 0) {
            catchTimeLeft = 0
            gameOver()
            return
        }
        if (catchStun > 0) catchStun -= dt
        catchSpawnTimer -= dt
        if (catchSpawnTimer <= 0) {
            spawnDrop()
            var elapsed = 45 - catchTimeLeft
            catchSpawnTimer = Math.max(0.42, 0.95 - elapsed * 0.012)
        }
        var kept = []
        for (var i = 0; i < drops.length; i++) {
            var d = drops[i]
            d.y += d.vy * dt
            if (d.y >= basketY - 2 && d.y <= basketY + 4
                    && Math.abs(d.x - basketX) <= 12) {
                if (d.bomb) {
                    score -= 3
                    catchStun = 0.45
                } else {
                    score++
                }
                continue
            }
            if (d.y > 52) continue
            kept.push(d)
        }
        drops = kept
    }

    // ---------- Mines (single-player) ----------
    // Board 7x7, cell 9, origin (-31.5,-26): corner 48.6 < 50.
    // Flag toggle button x[-13,13] y[39,47]: corner 48.7 < 50.
    property var mineGrid: []           // {mine,revealed,flagged,count}
    property bool minesPlaced: false
    property bool flagMode: false
    property int minesRevealed: 0
    property bool minesWon: false
    readonly property int minesN: 7
    readonly property int minesCount: 8

    function resetMines() {
        mineGrid = []
        for (var i = 0; i < minesN * minesN; i++)
            mineGrid.push({ mine: false, revealed: false,
                            flagged: false, count: 0 })
        minesPlaced = false
        flagMode = false
        minesRevealed = 0
        minesWon = false
    }
    function minesNeighbours(idx) {
        var x = idx % minesN, y = Math.floor(idx / minesN)
        var out = []
        for (var dy = -1; dy <= 1; dy++)
            for (var dx = -1; dx <= 1; dx++) {
                if (dx === 0 && dy === 0) continue
                var nx = x + dx, ny = y + dy
                if (nx >= 0 && nx < minesN && ny >= 0 && ny < minesN)
                    out.push(ny * minesN + nx)
            }
        return out
    }
    function placeMines(safeIdx) {
        // First tap always safe: exclude it and its neighbours.
        var excluded = {}
        excluded[safeIdx] = true
        var nb = minesNeighbours(safeIdx)
        for (var i = 0; i < nb.length; i++) excluded[nb[i]] = true
        var candidates = []
        for (var j = 0; j < minesN * minesN; j++)
            if (!excluded[j]) candidates.push(j)
        for (var m = 0; m < minesCount; m++) {
            var pick = Math.floor(nextFloat() * candidates.length)
                       % candidates.length
            mineGrid[candidates[pick]].mine = true
            candidates.splice(pick, 1)
        }
        for (var k = 0; k < minesN * minesN; k++) {
            var nbs = minesNeighbours(k)
            var c = 0
            for (var t = 0; t < nbs.length; t++)
                if (mineGrid[nbs[t]].mine) c++
            mineGrid[k].count = c
        }
        minesPlaced = true
    }
    function revealMine(idx) {
        var stack = [idx]
        while (stack.length > 0) {
            var cur = stack.pop()
            var cell = mineGrid[cur]
            if (cell.revealed || cell.flagged) continue
            cell.revealed = true
            minesRevealed++
            if (cell.count === 0 && !cell.mine) {
                var nbs = minesNeighbours(cur)
                for (var i = 0; i < nbs.length; i++)
                    if (!mineGrid[nbs[i]].revealed) stack.push(nbs[i])
            }
        }
        score = minesRevealed
    }
    function minesTap(ux, uy) {
        if (state === "over") return
        // Flag-mode toggle button.
        if (ux >= -13 && ux <= 13 && uy >= 39 && uy <= 47) {
            flagMode = !flagMode
            return
        }
        var col = Math.floor((ux + 31.5) / 9)
        var row = Math.floor((uy + 26) / 9)
        if (col < 0 || col >= minesN || row < 0 || row >= minesN) return
        var idx = row * minesN + col
        var cell = mineGrid[idx]
        if (flagMode) {
            if (!cell.revealed) cell.flagged = !cell.flagged
            return
        }
        if (cell.flagged || cell.revealed) return
        if (state === "ready") state = "play"
        if (!minesPlaced) placeMines(idx)
        if (cell.mine) {
            for (var i = 0; i < mineGrid.length; i++)
                if (mineGrid[i].mine) mineGrid[i].revealed = true
            gameOver()
            return
        }
        revealMine(idx)
        if (minesRevealed >= minesN * minesN - minesCount) {
            minesWon = true
            score = minesRevealed + 50
            gameOver()
        }
    }

    // ---------- Blocks (single-player) ----------
    // Well 10x16, cell 5, origin (-25,-38): corner 48.9 < 50.
    property var well: []               // 160 cells, 0 empty else type+1
    property var piece: null            // {type,rot,x,y}
    property int nextPieceType: 0
    property real blocksTimer: 0
    property int blocksLines: 0
    readonly property var tetrominoes: [
        [[0,0],[1,0],[2,0],[3,0]],          // I
        [[0,0],[1,0],[0,1],[1,1]],          // O
        [[0,0],[1,0],[2,0],[1,1]],          // T
        [[1,0],[2,0],[0,1],[1,1]],          // S
        [[0,0],[1,0],[1,1],[2,1]],          // Z
        [[0,0],[0,1],[1,1],[2,1]],          // J
        [[2,0],[0,1],[1,1],[2,1]]           // L
    ]
    readonly property var blockColors: ["#42A5F5", "#FFCA28", "#AB47BC",
                                        "#66BB6A", "#EF5350", "#5C6BC0",
                                        "#FF9800"]

    function resetBlocks() {
        well = []
        for (var i = 0; i < 160; i++) well.push(0)
        blocksLines = 0
        blocksTimer = 0
        nextPieceType = Math.floor(nextFloat() * 7) % 7
        spawnPiece()
    }
    function pieceCells(type, rot, px, py) {
        var cells = []
        var base = tetrominoes[type]
        for (var i = 0; i < 4; i++) {
            var x = base[i][0], y = base[i][1]
            for (var r = 0; r < rot; r++) {
                var nx = 2 - y, ny = x
                // O piece rotates in place; others around a 3-wide box
                if (type === 1) { nx = x; ny = y }
                else if (type === 0) { nx = y; ny = x }
                x = nx; y = ny
            }
            cells.push({ x: px + x, y: py + y })
        }
        return cells
    }
    function pieceCollides(type, rot, px, py) {
        var cells = pieceCells(type, rot, px, py)
        for (var i = 0; i < 4; i++) {
            var c = cells[i]
            if (c.x < 0 || c.x >= 10 || c.y >= 16) return true
            if (c.y >= 0 && well[c.y * 10 + c.x] !== 0) return true
        }
        return false
    }
    function spawnPiece() {
        var type = nextPieceType
        nextPieceType = Math.floor(nextFloat() * 7) % 7
        piece = { type: type, rot: 0, x: 3, y: -1 }
        blocksTimer = 0
        if (pieceCollides(type, 0, 3, -1)
                || pieceCollides(type, 0, 3, 0)) {
            // Try one row up before declaring game over.
            piece.y = -2
            if (pieceCollides(type, 0, 3, -2)) gameOver()
        }
    }
    function blocksLevel() {
        return Math.floor(blocksLines / 5) + 1
    }
    function lockPiece() {
        var cells = pieceCells(piece.type, piece.rot, piece.x, piece.y)
        for (var i = 0; i < 4; i++) {
            var c = cells[i]
            if (c.y < 0) { gameOver(); return }
            well[c.y * 10 + c.x] = piece.type + 1
        }
        // Clear full lines.
        var cleared = 0
        var kept = []
        for (var y = 0; y < 16; y++) {
            var full = true
            for (var x = 0; x < 10; x++)
                if (well[y * 10 + x] === 0) full = false
            if (full) cleared++
            else kept.push(y)
        }
        if (cleared > 0) {
            var table = [0, 100, 300, 500, 800]
            score += table[cleared]
            blocksLines += cleared
            var next = []
            for (var e = 0; e < cleared * 10; e++) next.push(0)
            for (var r = 0; r < kept.length; r++)
                for (var cx = 0; cx < 10; cx++)
                    next.push(well[kept[r] * 10 + cx])
            well = next
        }
        spawnPiece()
    }
    function movePiece(dx) {
        if (state !== "play" || !piece) return
        if (!pieceCollides(piece.type, piece.rot, piece.x + dx, piece.y))
            piece.x += dx
    }
    function rotatePiece() {
        if (state !== "play" || !piece) return
        var rot = (piece.rot + 1) % 4
        var kicks = [0, -1, 1, -2, 2]
        for (var i = 0; i < kicks.length; i++) {
            if (!pieceCollides(piece.type, rot,
                               piece.x + kicks[i], piece.y)) {
                piece.x += kicks[i]
                piece.rot = rot
                return
            }
        }
    }
    function hardDrop() {
        if (state !== "play" || !piece) return
        var rows = 0
        while (!pieceCollides(piece.type, piece.rot,
                              piece.x, piece.y + 1)) {
            piece.y++
            rows++
        }
        score += rows
        lockPiece()
    }
    function updateBlocks(dt) {
        if (state !== "play" || !piece) return
        blocksTimer += dt
        var interval = Math.max(0.12, 0.8 - (blocksLevel() - 1) * 0.09)
        while (blocksTimer >= interval && state === "play") {
            blocksTimer -= interval
            if (!pieceCollides(piece.type, piece.rot,
                               piece.x, piece.y + 1))
                piece.y++
            else
                lockPiece()
        }
    }

    // ---------- Asteroids (single-player) ----------
    property real shipX: 0
    property real shipY: 30
    property var bullets: []            // {x,y}
    property var rocks: []              // {x,y,vx,vy,r,big,seed}
    property int astroLives: 3
    property real astroInvuln: 0
    property real astroFireTimer: 0
    property real astroSpawnTimer: 0
    property real astroElapsed: 0

    function resetAsteroids() {
        shipX = 0
        shipY = 30
        bullets = []
        rocks = []
        astroLives = 3
        astroInvuln = 0
        astroFireTimer = 0
        astroSpawnTimer = 1.2
        astroElapsed = 0
        spawnRock()
        spawnRock()
        spawnRock()
    }
    function spawnRock() {
        rocks.push({
            x: -36 + nextFloat() * 72, y: -50,
            vx: (nextFloat() - 0.5) * 16,
            vy: 11 + nextFloat() * 9 + astroElapsed * 0.08,
            r: 6, big: true, seed: nextFloat() * 10
        })
    }
    function updateAsteroids(dt) {
        if (state !== "play") return
        astroElapsed += dt
        if (astroInvuln > 0) astroInvuln -= dt
        astroFireTimer -= dt
        if (astroFireTimer <= 0) {
            astroFireTimer = 0.28
            bullets.push({ x: shipX, y: shipY - 5 })
        }
        astroSpawnTimer -= dt
        if (astroSpawnTimer <= 0) {
            astroSpawnTimer = Math.max(0.9, 2.2 - astroElapsed * 0.02)
            spawnRock()
        }
        var keptBullets = []
        for (var bi = 0; bi < bullets.length; bi++) {
            var b = bullets[bi]
            b.y -= 88 * dt
            if (b.y > -54) keptBullets.push(b)
        }
        bullets = keptBullets
        var keptRocks = []
        for (var ri = 0; ri < rocks.length; ri++) {
            var rock = rocks[ri]
            rock.x += rock.vx * dt
            rock.y += rock.vy * dt
            if (rock.x < -50) rock.x = 50
            if (rock.x > 50) rock.x = -50
            if (rock.y > 56) continue
            // bullet hits
            var hit = false
            for (var bj = 0; bj < bullets.length; bj++) {
                var bullet = bullets[bj]
                var bdx = bullet.x - rock.x, bdy = bullet.y - rock.y
                if (bdx * bdx + bdy * bdy < rock.r * rock.r) {
                    bullets.splice(bj, 1)
                    hit = true
                    break
                }
            }
            if (hit) {
                score += rock.big ? 10 : 20
                if (rock.big) {
                    keptRocks.push({ x: rock.x - 3, y: rock.y,
                        vx: rock.vx - 13, vy: rock.vy + 5,
                        r: 3.4, big: false, seed: rock.seed + 1 })
                    keptRocks.push({ x: rock.x + 3, y: rock.y,
                        vx: rock.vx + 13, vy: rock.vy + 5,
                        r: 3.4, big: false, seed: rock.seed + 2 })
                }
                continue
            }
            // ship hit
            var sdx = shipX - rock.x, sdy = shipY - rock.y
            var rr2 = rock.r + 3.4
            if (astroInvuln <= 0 && sdx * sdx + sdy * sdy < rr2 * rr2) {
                astroLives--
                astroInvuln = 2
                if (astroLives <= 0) {
                    gameOver()
                    return
                }
                continue
            }
            keptRocks.push(rock)
        }
        rocks = keptRocks
    }

    // ---------- Reaction (race, GAMES.md) ----------
    // 5 rounds; one seeded float per round at round start:
    // delay = 1200 + float*2800 ms. False start 1000 ms,
    // no tap in 2000 ms of green = 2000 ms.
    // Score = max(0, 5000 - totalMs). STATE aux = rounds done.
    property int reactRound: 0
    property int reactTotalMs: 0
    property string reactPhase: "idle"  // idle|wait|green|flash|done
    property real reactTimer: 0
    property double reactGreenAt: 0
    property int reactLastMs: -1
    property bool reactTooSoon: false

    function resetReaction() {
        reactRound = 0
        reactTotalMs = 0
        reactPhase = "idle"
        reactTimer = 0
        reactLastMs = -1
        reactTooSoon = false
    }
    function startReactionRound() {
        reactPhase = "wait"
        reactTimer = 1.2 + nextFloat() * 2.8
        reactTooSoon = false
    }
    function finishReactionRound(ms, tooSoon) {
        reactTotalMs += ms
        reactRound++
        reactLastMs = ms
        reactTooSoon = tooSoon
        score = Math.max(0, 5000 - reactTotalMs)
        if (reactRound >= 5) {
            reactPhase = "done"
            gameOver()
        } else {
            reactPhase = "flash"
            reactTimer = 0.9
        }
    }
    function updateReaction(dt) {
        if (state !== "play") return
        reactTimer -= dt
        if (reactTimer > 0) return
        if (reactPhase === "wait") {
            reactPhase = "green"
            reactTimer = 2.0
            reactGreenAt = Date.now()
        } else if (reactPhase === "green") {
            finishReactionRound(2000, false)
        } else if (reactPhase === "flash") {
            startReactionRound()
        }
    }
    function reactionTap() {
        if (state !== "play") return
        if (reactPhase === "wait") {
            finishReactionRound(1000, true)
        } else if (reactPhase === "green") {
            var ms = Math.round(Date.now() - reactGreenAt)
            finishReactionRound(Math.max(0, Math.min(2000, ms)), false)
        }
    }

    // ---------- Number Rush (race) ----------
    // 4x4, tap 1..16 in order. Seeded Fisher-Yates from the end:
    // i=15..1, j=floor(float*(i+1)) — exactly 15 floats at start.
    // Score = tapped*100 + finish bonus. STATE aux = next target.
    // Board cell 15.5, origin (-31,-24): bottom corner 49.0 < 50.
    property var numGrid: []
    property int numNext: 1
    property real numElapsed: 0
    property int numWrongIdx: -1
    property real numWrongTimer: 0
    readonly property real numLeft: -31
    readonly property real numTop: -24
    readonly property real numCell: 15.5

    function resetNumbers() {
        numGrid = [1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16]
        for (var i = 15; i >= 1; i--) {
            var j = Math.floor(nextFloat() * (i + 1)) % (i + 1)
            var tmp = numGrid[i]
            numGrid[i] = numGrid[j]
            numGrid[j] = tmp
        }
        numNext = 1
        numElapsed = 0
        numWrongIdx = -1
        numWrongTimer = 0
    }
    function updateNumbers(dt) {
        if (state !== "play") return
        numElapsed += dt
        if (numWrongTimer > 0) numWrongTimer -= dt
        if (numElapsed >= 90) {
            numElapsed = 90
            score = (numNext - 1) * 100
            gameOver()
        }
    }
    function numbersTap(ux, uy) {
        if (state !== "play") return
        var col = Math.floor((ux - numLeft) / numCell)
        var row = Math.floor((uy - numTop) / numCell)
        if (col < 0 || col > 3 || row < 0 || row > 3) return
        var idx = row * 4 + col
        if (numGrid[idx] === numNext) {
            numNext++
            score = (numNext - 1) * 100
            if (numNext > 16) {
                score += Math.floor(Math.max(0,
                    90000 - numElapsed * 1000) / 100)
                gameOver()
            }
        } else if (numGrid[idx] > numNext) {
            numWrongIdx = idx
            numWrongTimer = 0.35
        }
    }

    // ---------- Memory Pairs (race) ----------
    // 4x3 cards, 6 pairs. Seeded Fisher-Yates from the end:
    // i=11..1, j=floor(float*(i+1)) — exactly 11 floats at start.
    // Score = pairs*200 - flips*5 (min 0) + finish bonus.
    // STATE aux = pairs found. Board origin (-32,-25), card 16x18.
    property var pairDeck: []
    property var pairState: []          // 0 down, 1 up, 2 matched
    property int pairFirst: -1
    property int pairSecond: -1
    property real pairLockTimer: 0
    property int pairFlips: 0
    property int pairFound: 0
    property real pairElapsed: 0
    readonly property var pairColors: ["#EF5350", "#42A5F5", "#FFCA28",
                                       "#66BB6A", "#AB47BC", "#FF9800"]
    readonly property real pairLeft: -32
    readonly property real pairTop: -25
    readonly property real pairCellW: 16
    readonly property real pairCellH: 18

    function resetPairs() {
        pairDeck = [0,0,1,1,2,2,3,3,4,4,5,5]
        for (var i = 11; i >= 1; i--) {
            var j = Math.floor(nextFloat() * (i + 1)) % (i + 1)
            var tmp = pairDeck[i]
            pairDeck[i] = pairDeck[j]
            pairDeck[j] = tmp
        }
        pairState = [0,0,0,0,0,0,0,0,0,0,0,0]
        pairFirst = -1
        pairSecond = -1
        pairLockTimer = 0
        pairFlips = 0
        pairFound = 0
        pairElapsed = 0
    }
    function pairsScore() {
        return Math.max(0, pairFound * 200 - pairFlips * 5)
    }
    function updatePairs(dt) {
        if (state !== "play") return
        pairElapsed += dt
        if (pairLockTimer > 0) {
            pairLockTimer -= dt
            if (pairLockTimer <= 0) {
                if (pairFirst >= 0) pairState[pairFirst] = 0
                if (pairSecond >= 0) pairState[pairSecond] = 0
                pairFirst = -1
                pairSecond = -1
                pairState = pairState.slice()
            }
        }
        if (pairElapsed >= 120) {
            pairElapsed = 120
            score = pairsScore()
            gameOver()
        }
    }
    function pairsTap(ux, uy) {
        if (state !== "play" || pairLockTimer > 0) return
        var col = Math.floor((ux - pairLeft) / pairCellW)
        var row = Math.floor((uy - pairTop) / pairCellH)
        if (col < 0 || col > 3 || row < 0 || row > 2) return
        var idx = row * 4 + col
        if (pairState[idx] !== 0) return
        pairState[idx] = 1
        pairState = pairState.slice()
        pairFlips++
        score = pairsScore()
        if (pairFirst < 0) {
            pairFirst = idx
            return
        }
        pairSecond = idx
        if (pairDeck[pairFirst] === pairDeck[idx]) {
            pairState[pairFirst] = 2
            pairState[idx] = 2
            pairState = pairState.slice()
            pairFound++
            pairFirst = -1
            pairSecond = -1
            score = pairsScore()
            if (pairFound >= 6) {
                score += Math.floor(Math.max(0,
                    120000 - pairElapsed * 1000) / 200)
                gameOver()
            }
        } else {
            pairLockTimer = 0.7
        }
    }

    // ---------- Fruit Slice (race, 45 s) ----------
    // Seeded spawns every 700 ms; per spawn consume in order:
    // x float, vx float, vy float, kind float (<0.18 bomb).
    // Gravity 55 u/s^2, radius 6, slice if swipe segment passes
    // within radius+2 of centre. Fruit +10, bomb -30 + 1 s stun.
    property var fruits: []             // {x,y,vx,vy,bomb,color}
    property var sliceParticles: []     // {x,y,vx,vy,life,color}
    property var sliceTrail: []         // {x,y,age}
    property real sliceTimeLeft: 45
    property real sliceSpawnTimer: 0
    property real sliceStun: 0
    readonly property var fruitColors: ["#EF5350", "#FF9800", "#FFCA28",
                                        "#66BB6A", "#AB47BC"]

    function resetSlice() {
        fruits = []
        sliceParticles = []
        sliceTrail = []
        sliceTimeLeft = 45
        sliceSpawnTimer = 0.7
        sliceStun = 0
    }
    function spawnFruit() {
        // Seeding order (GAMES.md): x, vx, vy, kind.
        var x = -40 + nextFloat() * 80
        var vx = -18 + nextFloat() * 36
        var vy = -(62 + nextFloat() * 22)
        var kind = nextFloat()
        fruits.push({ x: x, y: 52, vx: vx, vy: vy,
                      bomb: kind < 0.18,
                      color: Math.floor(kind * 10) % 5 })
    }
    function updateSlice(dt) {
        if (state !== "play") return
        sliceTimeLeft -= dt
        if (sliceTimeLeft <= 0) {
            sliceTimeLeft = 0
            gameOver()
            return
        }
        if (sliceStun > 0) sliceStun -= dt
        sliceSpawnTimer -= dt
        if (sliceSpawnTimer <= 0) {
            spawnFruit()
            sliceSpawnTimer = 0.7
        }
        var kept = []
        for (var i = 0; i < fruits.length; i++) {
            var f = fruits[i]
            f.vy += 55 * dt
            f.x += f.vx * dt
            f.y += f.vy * dt
            if (f.y > 58 && f.vy > 0) continue
            kept.push(f)
        }
        fruits = kept
        var keptP = []
        for (var pi = 0; pi < sliceParticles.length; pi++) {
            var pt = sliceParticles[pi]
            pt.life -= dt
            if (pt.life <= 0) continue
            pt.vy += 70 * dt
            pt.x += pt.vx * dt
            pt.y += pt.vy * dt
            keptP.push(pt)
        }
        sliceParticles = keptP
        var keptT = []
        for (var ti = 0; ti < sliceTrail.length; ti++) {
            sliceTrail[ti].age += dt
            if (sliceTrail[ti].age < 0.16) keptT.push(sliceTrail[ti])
        }
        sliceTrail = keptT
    }
    function segPointDist(x1, y1, x2, y2, px, py) {
        var dx = x2 - x1, dy = y2 - y1
        var len2 = dx * dx + dy * dy
        var t = len2 === 0 ? 0
            : Math.max(0, Math.min(1,
                ((px - x1) * dx + (py - y1) * dy) / len2))
        var qx = x1 + t * dx - px, qy = y1 + t * dy - py
        return Math.sqrt(qx * qx + qy * qy)
    }
    function sliceDrag(ux, uy) {
        if (state !== "play" || sliceStun > 0) return
        sliceTrail.push({ x: ux, y: uy, age: 0 })
        if (sliceTrail.length > 14) sliceTrail.shift()
        sliceTrail = sliceTrail.slice()
        var kept = []
        for (var i = 0; i < fruits.length; i++) {
            var f = fruits[i]
            if (segPointDist(anchorUX, anchorUY, ux, uy, f.x, f.y) < 8) {
                if (f.bomb) {
                    score = Math.max(0, score - 30)
                    sliceStun = 1.0
                    sliceTrail = []
                } else {
                    score += 10
                    for (var k = 0; k < 8; k++) {
                        var ang = k * Math.PI / 4
                        sliceParticles.push({
                            x: f.x, y: f.y,
                            vx: Math.cos(ang) * 22,
                            vy: Math.sin(ang) * 22 - 8,
                            life: 0.45,
                            color: fruitColors[f.color] })
                    }
                }
                continue
            }
            kept.push(f)
        }
        fruits = kept
    }

    // ---------- Stack (single-player) ----------
    // Block slides above the tower; tap drops, overhang is cut.
    // Perfect within 1.5 units. Start width 44, height 7,
    // tower base at y=+38, camera keeps tower top near y=+10.
    // Score = floors*10 + perfects*25.
    property var stackBlocks: []        // {x (centre), w}, base first
    property var stackFalling: []       // {x,y,w,vy}
    property real stackX: 0
    property real stackW: 44
    property int stackDir: 1
    property int stackPerfects: 0
    property real stackCam: 0
    property real stackFlashTimer: 0
    readonly property var stackColors: ["#42A5F5", "#66BB6A", "#FFCA28",
                                        "#EF5350", "#AB47BC", "#FF9800",
                                        "#26C6DA"]

    function resetStack() {
        stackBlocks = [{ x: 0, w: 44 }]
        stackFalling = []
        stackW = 44
        stackDir = Math.random() < 0.5 ? -1 : 1
        stackX = stackDir > 0 ? -38 : 38
        stackPerfects = 0
        stackCam = 0
        stackFlashTimer = 0
    }
    function stackSpeed() {
        return Math.min(85, 34 + (stackBlocks.length - 1) * 2.2)
    }
    function updateStack(dt) {
        if (state !== "play") return
        stackX += stackDir * stackSpeed() * dt
        if (stackX > 38) { stackX = 38; stackDir = -1 }
        if (stackX < -38) { stackX = -38; stackDir = 1 }
        var targetCam = Math.max(0, stackBlocks.length * 7 - 28)
        stackCam += (targetCam - stackCam) * Math.min(1, dt * 6)
        if (stackFlashTimer > 0) stackFlashTimer -= dt
        var kept = []
        for (var i = 0; i < stackFalling.length; i++) {
            var f = stackFalling[i]
            f.vy += 160 * dt
            f.y += f.vy * dt
            if (f.y < 60) kept.push(f)
        }
        stackFalling = kept
    }
    function dropStack() {
        if (state !== "play") return
        var top = stackBlocks[stackBlocks.length - 1]
        var left = Math.max(stackX - stackW / 2, top.x - top.w / 2)
        var right = Math.min(stackX + stackW / 2, top.x + top.w / 2)
        var overlap = right - left
        var dropY = 38 - (stackBlocks.length + 1) * 7 + stackCam
        if (overlap <= 0) {
            stackFalling.push({ x: stackX, y: dropY, w: stackW, vy: 0 })
            gameOver()
            return
        }
        if (Math.abs(stackX - top.x) <= 1.5) {
            stackBlocks.push({ x: top.x, w: stackW })
            stackPerfects++
            stackFlashTimer = 0.8
        } else {
            var cutW = stackW - overlap
            var cutX = stackX < top.x
                ? left - cutW / 2 : right + cutW / 2
            stackFalling.push({ x: cutX, y: dropY, w: cutW, vy: 0 })
            stackBlocks.push({ x: (left + right) / 2, w: overlap })
            stackW = overlap
        }
        stackBlocks = stackBlocks.slice()
        score = (stackBlocks.length - 1) * 10 + stackPerfects * 25
        stackX = stackDir > 0 ? -38 : 38
    }

    // ---------- Lane Dodge (single-player) ----------
    // 3 lanes x=-26/0/+26, player at y=+30. Swipe or tap a side
    // third to change lane. Traffic spawns at top, never all
    // 3 lanes at once. Crash = over. Near-miss +5.
    // Score = floor(elapsed/0.5) + nearMisses*5.
    property int dodgeLane: 1
    property real dodgeX: 0
    property var traffic: []            // {lane,x,y,speed,color,passed}
    property real dodgeElapsed: 0
    property real dodgeSpawnTimer: 0
    property int dodgeNear: 0
    property real dodgeScroll: 0
    readonly property var trafficColors: ["#EF5350", "#FFCA28", "#AB47BC",
                                          "#FF9800", "#26C6DA", "#EC407A"]

    function resetDodge() {
        dodgeLane = 1
        dodgeX = 0
        traffic = []
        dodgeElapsed = 0
        dodgeSpawnTimer = 0.7
        dodgeNear = 0
        dodgeScroll = 0
    }
    function dodgeLaneX(lane) { return (lane - 1) * 26 }
    function spawnTraffic() {
        var lanes = [0, 1, 2]
        for (var i = 2; i >= 1; i--) {
            var j = Math.floor(Math.random() * (i + 1))
            var tmp = lanes[i]
            lanes[i] = lanes[j]
            lanes[j] = tmp
        }
        var count = (dodgeElapsed > 10 && Math.random() < 0.45) ? 2 : 1
        var baseSpeed = Math.min(95, 42 + dodgeElapsed * 0.55)
        for (var k = 0; k < count; k++) {
            traffic.push({
                lane: lanes[k], x: dodgeLaneX(lanes[k]), y: -58,
                speed: baseSpeed * (0.9 + Math.random() * 0.2),
                color: Math.floor(Math.random()
                                  * trafficColors.length),
                passed: false })
        }
    }
    function updateDodge(dt) {
        if (state !== "play") return
        dodgeElapsed += dt
        score = Math.floor(dodgeElapsed / 0.5) + dodgeNear * 5
        var targetX = dodgeLaneX(dodgeLane)
        var step = 170 * dt
        if (dodgeX < targetX) dodgeX = Math.min(targetX, dodgeX + step)
        else if (dodgeX > targetX)
            dodgeX = Math.max(targetX, dodgeX - step)
        dodgeScroll = (dodgeScroll
            + Math.min(95, 42 + dodgeElapsed * 0.55) * dt) % 14
        dodgeSpawnTimer -= dt
        if (dodgeSpawnTimer <= 0) {
            spawnTraffic()
            dodgeSpawnTimer = Math.max(0.55, 1.1 - dodgeElapsed * 0.009)
        }
        var kept = []
        for (var i = 0; i < traffic.length; i++) {
            var car = traffic[i]
            var prevY = car.y
            car.y += car.speed * dt
            if (!car.passed && prevY < 30 && car.y >= 30) {
                car.passed = true
                if (Math.abs(car.lane - dodgeLane) === 1) {
                    dodgeNear++
                    score = Math.floor(dodgeElapsed / 0.5)
                            + dodgeNear * 5
                }
            }
            if (Math.abs(car.x - dodgeX) < 10.5
                    && Math.abs(car.y - 30) < 15) {
                gameOver()
                return
            }
            if (car.y < 62) kept.push(car)
        }
        traffic = kept
    }
    function dodgeMove(dir) {
        dodgeLane = Math.max(0, Math.min(2, dodgeLane + dir))
    }

    // ---------- game input ----------
    property real anchorUX: 0
    property real anchorUY: 0
    property real pressUX: 0
    property real pressUY: 0
    property bool pressMoved: false
    property bool pressActed: false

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
        } else if (currentGame === "tap") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else if (Math.sqrt((ux - targetX) * (ux - targetX)
                               + (uy - targetY) * (uy - targetY))
                     <= targetR() + 2.5) {
                score++
                spawnTarget()
            }
        } else if (currentGame === "2048") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            // moves are swipes, handled in gameDrag
        } else if (currentGame === "simon") {
            if (state === "over") retrySingle()
            else if (state === "ready") {
                state = "play"
                simonNextRound()
            } else {
                var pad = simonPadAt(ux, uy)
                if (pad >= 0) simonTap(pad)
            }
        } else if (currentGame === "whack") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else whackTap(ux, uy)
        } else if (currentGame === "pong") {
            if (state === "over") retrySingle()
            else {
                pongPlayerX = clampPong(ux)
                if (state === "ready") state = "play"
            }
        } else if (currentGame === "catch") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
        } else if (currentGame === "mines") {
            if (state === "over") retrySingle()
            else minesTap(ux, uy)
        } else if (currentGame === "blocks") {
            if (state === "over") retrySingle()
            else if (state === "ready") {
                state = "play"
                pressActed = true // don't rotate on this tap's release
            }
            // rotate happens on release if it wasn't a swipe
        } else if (currentGame === "asteroids") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
        } else if (currentGame === "reaction") {
            if (state === "over") retrySingle()
            else if (state === "ready") {
                state = "play"
                startReactionRound()
            } else reactionTap()
        } else if (currentGame === "numbers") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else numbersTap(ux, uy)
        } else if (currentGame === "pairs") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else pairsTap(ux, uy)
        } else if (currentGame === "slice") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            // slicing happens on drag (swipe segment)
        } else if (currentGame === "stack") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else dropStack()
        } else if (currentGame === "dodge") {
            if (state === "over") retrySingle()
            else if (state === "ready") state = "play"
            else if (ux < -16.7) dodgeMove(-1)
            else if (ux > 16.7) dodgeMove(1)
        }
    }
    function gameRelease(ux, uy) {
        if (phase !== "racing" || state !== "play") return
        if (currentGame === "blocks" && !pressMoved && !pressActed)
            rotatePiece()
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
        } else if (currentGame === "pong") {
            pongPlayerX = clampPong(ux)
        } else if (currentGame === "catch") {
            if (catchStun <= 0)
                basketX = Math.max(-36, Math.min(36, ux))
        } else if (currentGame === "asteroids") {
            // Relative drag: ship follows finger movement.
            shipX = Math.max(-40, Math.min(40, shipX + ux - anchorUX))
            shipY = Math.max(-24, Math.min(44, shipY + uy - anchorUY))
            anchorUX = ux
            anchorUY = uy
        } else if (currentGame === "2048") {
            if (state !== "play" || pressActed) return
            var ddx = ux - pressUX, ddy = uy - pressUY
            if (Math.sqrt(ddx * ddx + ddy * ddy) > 8) {
                pressActed = true
                if (Math.abs(ddx) > Math.abs(ddy))
                    move2048(ddx > 0 ? 1 : -1, 0)
                else
                    move2048(0, ddy > 0 ? 1 : -1)
            }
        } else if (currentGame === "blocks") {
            if (state !== "play") return
            var bdx = ux - anchorUX, bdy = uy - anchorUY
            if (bdy > 12 && Math.abs(bdy) > Math.abs(bdx)
                    && !pressActed) {
                pressActed = true
                hardDrop()
            } else if (Math.abs(bdx) > 6) {
                movePiece(bdx > 0 ? 1 : -1)
                anchorUX = ux
                anchorUY = uy
            }
        } else if (currentGame === "slice") {
            sliceDrag(ux, uy)
            anchorUX = ux
            anchorUY = uy
        } else if (currentGame === "dodge") {
            if (state !== "play" || pressActed) return
            var ddx2 = ux - pressUX
            if (Math.abs(ddx2) > 12) {
                pressActed = true
                dodgeMove(ddx2 > 0 ? 1 : -1)
            }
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
        } else if (currentGame === "tap") {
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
        } else if (currentGame === "2048") {
            ctx.fillStyle = "#191410"
            ctx.fillRect(0, 0, w, h)
            rr(g2048Left - 2, g2048Top - 2, g2048Left + 66,
               g2048Top + 66, 3, "#2A211A")
            var tileColors = { 2: "#3A2E22", 4: "#4A3826", 8: "#B06A2C",
                16: "#C05A24", 32: "#C94F30", 64: "#D63C22",
                128: "#C9A227", 256: "#C9A227", 512: "#C9A227",
                1024: "#C9A227", 2048: "#FFD54F" }
            for (var ty = 0; ty < 4; ty++)
                for (var tx = 0; tx < 4; tx++) {
                    var v = grid2048[ty * 4 + tx]
                    var tl = g2048Left + tx * g2048Cell
                    var tt = g2048Top + ty * g2048Cell
                    rr(tl + 0.8, tt + 0.8, tl + g2048Cell - 0.8,
                       tt + g2048Cell - 0.8, 2,
                       v === 0 ? "#241C15"
                               : (tileColors[v] || "#FFD54F"))
                    if (v !== 0)
                        text(String(v), tl + g2048Cell / 2,
                             tt + g2048Cell / 2 + 2.6,
                             v < 100 ? 7.5 : (v < 1000 ? 6.5 : 5.5),
                             v <= 4 ? "#E8DCC8" : "#FFFFFF",
                             "center", true)
                }
            text(String(score), 0, -36, 8, "#FFFFFF", "center", true)
            if (mode === "multi")
                text(Math.ceil(time2048) + "s", 26, -36, 5.5,
                     time2048 < 10 ? "#EF5350" : "#B0A696",
                     "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Swipe to merge"), 0, 44, 4.8, "#B0A696",
                     "center", false)
        } else if (currentGame === "simon") {
            ctx.fillStyle = "#0D0D16"
            ctx.fillRect(0, 0, w, h)
            for (var pad = 0; pad < 4; pad++) {
                var pcol = pad % 2, prow = Math.floor(pad / 2)
                var pl = -31.5 + pcol * 33
                var pt = -28 + prow * 33
                var lit = simonFlash === pad
                rr(pl, pt, pl + 30, pt + 30, 5,
                   lit ? "#FFFFFF" : simonColors[pad])
                if (!lit)
                    rr(pl, pt, pl + 30, pt + 30, 5, "rgba(0,0,0,0.45)")
                if (lit)
                    rr(pl + 2, pt + 2, pl + 28, pt + 28, 4,
                       simonColors[pad])
            }
            circle(0, 3.5, 9, "#14141F")
            text(String(score), 0, 6.5, 8, "#FFFFFF", "center", true)
            text(state === "ready" ? qsTr("Tap to start")
                 : simonPhase === "show" ? qsTr("Watch…")
                 : simonPhase === "input" ? qsTr("Your turn")
                 : "", 0, -36, 5.5, "#B0B0C8", "center", true)
        } else if (currentGame === "whack") {
            ctx.fillStyle = "#12240F"
            ctx.fillRect(0, 0, w, h)
            for (var hr = 0; hr < 3; hr++)
                for (var hc = 0; hc < 3; hc++) {
                    var hx = -31.5 + hc * 21 + 10.5
                    var hy = -26 + hr * 21 + 10.5
                    circle(hx, hy + 2, 8.6, "#0A1808")
                    circle(hx, hy + 2, 7.4, "#1E3A18")
                    if (moleUp && moleHole === hr * 3 + hc) {
                        var pop = Math.min(1, moleTimer / 0.15)
                        var mr = 6.4 * pop
                        circle(hx - mr * 0.62, hy - mr * 0.95,
                               mr * 0.34, "#8D6E63")
                        circle(hx + mr * 0.62, hy - mr * 0.95,
                               mr * 0.34, "#8D6E63")
                        circle(hx, hy - 1, mr, "#A1887F")
                        circle(hx, hy + mr * 0.42, mr * 0.52, "#D7CCC8")
                        circle(hx - mr * 0.36, hy - mr * 0.34,
                               mr * 0.15, "#212121")
                        circle(hx + mr * 0.36, hy - mr * 0.34,
                               mr * 0.15, "#212121")
                        circle(hx, hy + mr * 0.18, mr * 0.2, "#EF5350")
                    }
                }
            text(String(score), 0, -36, 8, "#FFFFFF", "center", true)
            text(Math.ceil(whackTimeLeft) + "s", 26, -36, 5.5,
                 whackTimeLeft < 6 ? "#EF5350" : "#A5D6A7",
                 "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Tap to start"), 0, 44, 4.8, "#A5D6A7",
                     "center", false)
        } else if (currentGame === "pong") {
            ctx.fillStyle = "#0A0A12"
            ctx.fillRect(0, 0, w, h)
            for (var dash = -36; dash < 38; dash += 7)
                rect(dash, -0.5, dash + 3.5, 0.5, "#2A2A3E")
            rr(pongAiX - pongPaddleW / 2, -pongPaddleY - 1.6,
               pongAiX + pongPaddleW / 2, -pongPaddleY + 1.6, 1.6,
               "#EF5350")
            rr(pongPlayerX - pongPaddleW / 2, pongPaddleY - 1.6,
               pongPlayerX + pongPaddleW / 2, pongPaddleY + 1.6, 1.6,
               "#42A5F5")
            circle(pongBallX, pongBallY, 2.1, "#FFFFFF")
            text(pongAiGoals + " : " + score, 0, -30, 8, "#FFFFFF",
                 "center", true)
            if (state === "ready")
                text(qsTr("Drag to move · first to 5"), 0, 24, 4.8,
                     "#B0B0C8", "center", false)
        } else if (currentGame === "catch") {
            ctx.fillStyle = catchStun > 0 ? "#2A0E14" : "#0B1026"
            ctx.fillRect(0, 0, w, h)
            for (var si2 = 0; si2 < 36; si2++) {
                var starX = -48 + ((si2 * 37) % 96)
                var starY = -48 + ((si2 * 53) % 80)
                circle(starX, starY, 0.35, "#3A4470")
            }
            for (var di = 0; di < drops.length; di++) {
                var drop = drops[di]
                if (drop.bomb) {
                    circle(drop.x, drop.y, 3.6, "#212121")
                    circle(drop.x - 1.2, drop.y - 1.2, 1.1, "#616161")
                    rect(drop.x - 0.5, drop.y - 5.4, drop.x + 0.5,
                         drop.y - 3.4, "#8D6E63")
                    circle(drop.x, drop.y - 5.8, 0.9, "#FF9800")
                } else {
                    // five-point star
                    ctx.fillStyle = "#FFD54F"
                    ctx.beginPath()
                    for (var sp = 0; sp < 10; sp++) {
                        var sang = -Math.PI / 2 + sp * Math.PI / 5
                        var srad = sp % 2 === 0 ? 4.2 : 1.9
                        var spx = X(drop.x + Math.cos(sang) * srad)
                        var spy = Y(drop.y + Math.sin(sang) * srad)
                        if (sp === 0) ctx.moveTo(spx, spy)
                        else ctx.lineTo(spx, spy)
                    }
                    ctx.closePath()
                    ctx.fill()
                }
            }
            // basket
            rr(basketX - 12, basketY - 1, basketX + 12, basketY + 2,
               1.5, "#8D6E63")
            rr(basketX - 10, basketY + 2, basketX + 10, basketY + 7,
               1.5, "#6D4C41")
            rect(basketX - 6, basketY + 2, basketX - 4.6, basketY + 7,
                 "#5D4037")
            rect(basketX - 0.7, basketY + 2, basketX + 0.7, basketY + 7,
                 "#5D4037")
            rect(basketX + 4.6, basketY + 2, basketX + 6, basketY + 7,
                 "#5D4037")
            text(String(score), 0, -38, 9, "#FFFFFF", "center", true)
            text(Math.ceil(catchTimeLeft) + "s", 26, -38, 5.5,
                 catchTimeLeft < 6 ? "#EF5350" : "#9FA8DA",
                 "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Drag the basket · tap to start"), 0, 24, 4.8,
                     "#9FA8DA", "center", false)
        } else if (currentGame === "mines") {
            ctx.fillStyle = "#101418"
            ctx.fillRect(0, 0, w, h)
            var numColors = ["", "#42A5F5", "#66BB6A", "#EF5350",
                             "#AB47BC", "#FF9800", "#26C6DA",
                             "#FFFFFF", "#B0B0B0"]
            for (var my = 0; my < minesN; my++)
                for (var mx = 0; mx < minesN; mx++) {
                    var mcell = mineGrid[my * minesN + mx]
                    var ml = -31.5 + mx * 9
                    var mt = -26 + my * 9
                    rr(ml + 0.4, mt + 0.4, ml + 8.6, mt + 8.6, 1.4,
                       mcell.revealed ? "#1C232B" : "#2E3B47")
                    if (mcell.revealed && mcell.mine) {
                        circle(ml + 4.5, mt + 4.5, 2.6, "#EF5350")
                        circle(ml + 3.7, mt + 3.7, 0.8, "#FFCDD2")
                    } else if (mcell.revealed && mcell.count > 0) {
                        text(String(mcell.count), ml + 4.5, mt + 6.4,
                             5.5, numColors[mcell.count], "center", true)
                    } else if (mcell.flagged) {
                        rect(ml + 4.1, mt + 1.8, ml + 4.9, mt + 7.4,
                             "#CFD8DC")
                        ctx.fillStyle = "#EF5350"
                        ctx.beginPath()
                        ctx.moveTo(X(ml + 4.9), Y(mt + 1.8))
                        ctx.lineTo(X(ml + 8), Y(mt + 3.4))
                        ctx.lineTo(X(ml + 4.9), Y(mt + 5))
                        ctx.closePath()
                        ctx.fill()
                    }
                }
            text(String(score), 0, -36, 8, "#FFFFFF", "center", true)
            // flag-mode toggle
            rr(-13, 39, 13, 47, 4, flagMode ? "#7D2E2E" : "#26313C")
            text(flagMode ? qsTr("Flag: on") : qsTr("Flag: off"),
                 0, 44.6, 4.6, "#FFFFFF", "center", true)
        } else if (currentGame === "blocks") {
            ctx.fillStyle = "#0D0D16"
            ctx.fillRect(0, 0, w, h)
            rr(-26.5, -39.5, 26.5, 43.5, 2, "#16161F")
            for (var wy = 0; wy < 16; wy++)
                for (var wx = 0; wx < 10; wx++) {
                    var wv = well[wy * 10 + wx]
                    if (wv !== 0)
                        rr(-25 + wx * 5 + 0.3, -38 + wy * 5 + 0.3,
                           -25 + wx * 5 + 4.7, -38 + wy * 5 + 4.7,
                           0.9, blockColors[wv - 1])
                }
            if (piece && state !== "over") {
                var pcells = pieceCells(piece.type, piece.rot,
                                        piece.x, piece.y)
                for (var pci = 0; pci < 4; pci++) {
                    var pc = pcells[pci]
                    if (pc.y < 0) continue
                    rr(-25 + pc.x * 5 + 0.3, -38 + pc.y * 5 + 0.3,
                       -25 + pc.x * 5 + 4.7, -38 + pc.y * 5 + 4.7,
                       0.9, blockColors[piece.type])
                }
            }
            // next piece preview + stats on the right
            text(qsTr("Next"), 36, -34, 4.4, "#8E8EA8", "center", false)
            var ncells = tetrominoes[nextPieceType]
            for (var nci = 0; nci < 4; nci++)
                rr(30 + ncells[nci][0] * 3.4, -31 + ncells[nci][1] * 3.4,
                   30 + ncells[nci][0] * 3.4 + 3.1,
                   -31 + ncells[nci][1] * 3.4 + 3.1, 0.7,
                   blockColors[nextPieceType])
            text(String(score), 36, -14, 6, "#FFFFFF", "center", true)
            text(blocksLines + " lines", 36, -7, 4.2, "#8E8EA8",
                 "center", false)
            text("Lv " + blocksLevel(), 36, -1, 4.2, "#8E8EA8",
                 "center", false)
            if (state === "ready")
                text(qsTr("Tap to start"), 0, 10, 5.5, "#FFFFFF",
                     "center", true)
        } else if (currentGame === "asteroids") {
            ctx.fillStyle = "#05050E"
            ctx.fillRect(0, 0, w, h)
            for (var asi = 0; asi < 40; asi++) {
                var asx = -48 + ((asi * 41) % 96)
                var asy = -48 + ((asi * 59) % 96)
                circle(asx, asy, 0.35, "#33334D")
            }
            for (var ari = 0; ari < rocks.length; ari++) {
                var rock2 = rocks[ari]
                ctx.fillStyle = "#8D8D9E"
                ctx.beginPath()
                for (var rp = 0; rp < 8; rp++) {
                    var rang = rp * Math.PI / 4 + rock2.seed
                    var rrad = rock2.r
                        * (0.78 + 0.22 * Math.sin(rock2.seed * 7 + rp * 2.3))
                    var rpx = X(rock2.x + Math.cos(rang) * rrad)
                    var rpy = Y(rock2.y + Math.sin(rang) * rrad)
                    if (rp === 0) ctx.moveTo(rpx, rpy)
                    else ctx.lineTo(rpx, rpy)
                }
                ctx.closePath()
                ctx.fill()
                circle(rock2.x - rock2.r * 0.3, rock2.y - rock2.r * 0.2,
                       rock2.r * 0.22, "#6E6E7E")
            }
            for (var abi = 0; abi < bullets.length; abi++)
                rect(bullets[abi].x - 0.45, bullets[abi].y - 2.2,
                     bullets[abi].x + 0.45, bullets[abi].y + 2.2,
                     "#FFD54F")
            if (state !== "over"
                    && (astroInvuln <= 0
                        || Math.floor(timeSec * 8) % 2 === 0)) {
                ctx.fillStyle = "#42A5F5"
                ctx.beginPath()
                ctx.moveTo(X(shipX), Y(shipY - 5))
                ctx.lineTo(X(shipX - 3.6), Y(shipY + 3.6))
                ctx.lineTo(X(shipX), Y(shipY + 1.8))
                ctx.lineTo(X(shipX + 3.6), Y(shipY + 3.6))
                ctx.closePath()
                ctx.fill()
                circle(shipX, shipY - 0.6, 1.3, "#BBDEFB")
                // engine flame
                ctx.fillStyle = "#FF9800"
                ctx.beginPath()
                ctx.moveTo(X(shipX - 1.4), Y(shipY + 3.2))
                ctx.lineTo(X(shipX), Y(shipY + 6.4
                            + Math.sin(timeSec * 24) * 1.1))
                ctx.lineTo(X(shipX + 1.4), Y(shipY + 3.2))
                ctx.closePath()
                ctx.fill()
            }
            text(String(score), 0, -38, 8, "#FFFFFF", "center", true)
            for (var ali = 0; ali < astroLives; ali++)
                circle(18 + ali * 6, -40.5, 2, "#42A5F5")
            if (state === "ready")
                text(qsTr("Drag to fly · tap to start"), 0, 16, 4.8,
                     "#9FA8DA", "center", false)
        } else if (currentGame === "reaction") {
            var reactBg = state === "ready" ? "#14141F"
                : reactPhase === "green" ? "#2E7D32"
                : reactPhase === "flash"
                  ? (reactTooSoon ? "#4A1420" : "#12351F")
                  : "#B71C1C"
            ctx.fillStyle = reactBg
            ctx.fillRect(0, 0, w, h)
            if (state === "ready") {
                text(qsTr("Reaction"), 0, -8, 9, "#FFFFFF", "center", true)
                text(qsTr("Wait for green, then tap fast!"), 0, 2, 4.8,
                     "#B0B0C8", "center", false)
                text(qsTr("5 rounds · tap to start"), 0, 10, 4.4,
                     "#8E8EA8", "center", false)
            } else if (reactPhase === "wait") {
                text(qsTr("Wait for green…"), 0, 2, 7.5, "#FFFFFF",
                     "center", true)
            } else if (reactPhase === "green") {
                text(qsTr("TAP!"), 0, 6, 16, "#FFFFFF", "center", true)
            } else if (reactPhase === "flash") {
                text(reactTooSoon ? qsTr("Too soon! +1000ms")
                                  : reactLastMs + " ms",
                     0, 2, 8, "#FFFFFF", "center", true)
            }
            if (state !== "ready") {
                text(qsTr("Round %1/5").arg(Math.min(5, reactRound + 1)),
                     0, -34, 5.5, "rgba(255,255,255,0.85)",
                     "center", true)
                text(String(score), 0, 40, 7, "#FFFFFF", "center", true)
            }
        } else if (currentGame === "numbers") {
            ctx.fillStyle = "#0E141B"
            ctx.fillRect(0, 0, w, h)
            for (var ni = 0; ni < 16; ni++) {
                var ncol = ni % 4, nrow = Math.floor(ni / 4)
                var nl = numLeft + ncol * numCell
                var nt = numTop + nrow * numCell
                var nval = numGrid[ni]
                var shake = (ni === numWrongIdx && numWrongTimer > 0)
                    ? Math.sin(timeSec * 60) * 1.2 : 0
                rr(nl + 0.7 + shake, nt + 0.7,
                   nl + numCell - 0.7 + shake, nt + numCell - 0.7, 2.2,
                   ni === numWrongIdx && numWrongTimer > 0 ? "#7D2E2E"
                   : nval < numNext ? "#17202A" : "#243447")
                if (nval === numNext && state === "play") {
                    ctx.lineWidth = 0.7 * u
                    ctx.strokeStyle = "#FFD54F"
                    ctx.beginPath()
                    ctx.rect(X(nl + 0.7), Y(nt + 0.7),
                             (numCell - 1.4) * u, (numCell - 1.4) * u)
                    ctx.stroke()
                }
                text(String(nval), nl + numCell / 2 + shake,
                     nt + numCell / 2 + 2.6, 7,
                     nval < numNext ? "#546E7A" : "#FFFFFF",
                     "center", true)
            }
            text(String(score), 0, -34, 8, "#FFFFFF", "center", true)
            text(numElapsed.toFixed(1) + "s", 27, -34, 5,
                 numElapsed > 75 ? "#EF5350" : "#90A4AE", "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Tap 1 to 16 · tap to start"), 0, 45, 4.6,
                     "#90A4AE", "center", false)
            else if (state === "play")
                text(qsTr("Next: %1").arg(Math.min(16, numNext)),
                     0, 45, 4.8, "#FFD54F", "center", true)
        } else if (currentGame === "pairs") {
            ctx.fillStyle = "#120E1B"
            ctx.fillRect(0, 0, w, h)
            for (var ci2 = 0; ci2 < 12; ci2++) {
                var ccol = ci2 % 4, crow = Math.floor(ci2 / 4)
                var cl = pairLeft + ccol * pairCellW
                var ct = pairTop + crow * pairCellH
                var cstate = pairState[ci2]
                rr(cl + 0.8, ct + 0.8, cl + pairCellW - 0.8,
                   ct + pairCellH - 0.8, 2.2,
                   cstate === 0 ? "#2C2440"
                   : cstate === 2 ? "#1B2A1E" : "#3A3157")
                var ccx = cl + pairCellW / 2, ccy = ct + pairCellH / 2
                if (cstate === 0) {
                    text("?", ccx, ccy + 2.6, 7.5, "#7E739E",
                         "center", true)
                } else {
                    var shape = pairDeck[ci2]
                    var scol = pairColors[shape]
                    ctx.fillStyle = scol
                    ctx.strokeStyle = scol
                    if (shape === 0) {
                        circle(ccx, ccy, 4.6, scol)
                    } else if (shape === 1) {
                        ctx.beginPath()
                        ctx.moveTo(X(ccx), Y(ccy - 5))
                        ctx.lineTo(X(ccx + 5), Y(ccy + 4.2))
                        ctx.lineTo(X(ccx - 5), Y(ccy + 4.2))
                        ctx.closePath()
                        ctx.fill()
                    } else if (shape === 2) {
                        rr(ccx - 4.4, ccy - 4.4, ccx + 4.4, ccy + 4.4,
                           1, scol)
                    } else if (shape === 3) {
                        ctx.beginPath()
                        for (var sp2 = 0; sp2 < 10; sp2++) {
                            var sang2 = -Math.PI / 2 + sp2 * Math.PI / 5
                            var srad2 = sp2 % 2 === 0 ? 5.4 : 2.4
                            var spx2 = X(ccx + Math.cos(sang2) * srad2)
                            var spy2 = Y(ccy + Math.sin(sang2) * srad2)
                            if (sp2 === 0) ctx.moveTo(spx2, spy2)
                            else ctx.lineTo(spx2, spy2)
                        }
                        ctx.closePath()
                        ctx.fill()
                    } else if (shape === 4) {
                        ctx.beginPath()
                        ctx.moveTo(X(ccx), Y(ccy - 5.4))
                        ctx.lineTo(X(ccx + 4.4), Y(ccy))
                        ctx.lineTo(X(ccx), Y(ccy + 5.4))
                        ctx.lineTo(X(ccx - 4.4), Y(ccy))
                        ctx.closePath()
                        ctx.fill()
                    } else {
                        rect(ccx - 1.6, ccy - 5.2, ccx + 1.6,
                             ccy + 5.2, scol)
                        rect(ccx - 5.2, ccy - 1.6, ccx + 5.2,
                             ccy + 1.6, scol)
                    }
                }
            }
            text(String(score), 0, -34, 8, "#FFFFFF", "center", true)
            text(pairFound + "/6", 27, -34, 5.5, "#B39DDB",
                 "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Find the pairs · tap to start"), 0, 40, 4.6,
                     "#B39DDB", "center", false)
            else
                text(Math.floor(pairElapsed) + "s · "
                     + pairFlips + qsTr(" flips"), 0, 40, 4.6,
                     "#8E82B0", "center", false)
        } else if (currentGame === "slice") {
            ctx.fillStyle = sliceStun > 0 ? "#2A0E14" : "#171106"
            ctx.fillRect(0, 0, w, h)
            for (var fi = 0; fi < fruits.length; fi++) {
                var fruit = fruits[fi]
                if (fruit.bomb) {
                    circle(fruit.x, fruit.y, 6, "#212121")
                    circle(fruit.x - 2, fruit.y - 2, 1.8, "#616161")
                    rect(fruit.x - 0.7, fruit.y - 8.6, fruit.x + 0.7,
                         fruit.y - 5.6, "#8D6E63")
                    circle(fruit.x, fruit.y - 9.2, 1.4, "#FF9800")
                } else {
                    circle(fruit.x, fruit.y, 6,
                           fruitColors[fruit.color])
                    circle(fruit.x - 2, fruit.y - 2, 1.9,
                           "rgba(255,255,255,0.45)")
                    ctx.fillStyle = "#66BB6A"
                    ctx.beginPath()
                    ctx.moveTo(X(fruit.x), Y(fruit.y - 5.6))
                    ctx.lineTo(X(fruit.x + 4.2), Y(fruit.y - 8.4))
                    ctx.lineTo(X(fruit.x + 1), Y(fruit.y - 4.6))
                    ctx.closePath()
                    ctx.fill()
                }
            }
            for (var ppi = 0; ppi < sliceParticles.length; ppi++) {
                var part = sliceParticles[ppi]
                circle(part.x, part.y, 1.1, part.color)
            }
            if (sliceTrail.length > 1) {
                ctx.lineWidth = 1.1 * u
                ctx.strokeStyle = "rgba(255,255,255,0.9)"
                ctx.beginPath()
                for (var tli = 0; tli < sliceTrail.length; tli++) {
                    var tp = sliceTrail[tli]
                    if (tli === 0) ctx.moveTo(X(tp.x), Y(tp.y))
                    else ctx.lineTo(X(tp.x), Y(tp.y))
                }
                ctx.stroke()
            }
            text(String(score), 0, -38, 9, "#FFFFFF", "center", true)
            text(Math.ceil(sliceTimeLeft) + "s", 27, -38, 5.5,
                 sliceTimeLeft < 8 ? "#EF5350" : "#FFCC80",
                 "center", true)
            if (sliceStun > 0)
                text(qsTr("Bomb!"), 0, 0, 9, "#EF5350", "center", true)
            if (state === "ready" && mode === "single")
                text(qsTr("Swipe to slice · tap to start"), 0, 24, 4.8,
                     "#FFCC80", "center", false)
        } else if (currentGame === "stack") {
            ctx.fillStyle = "#0B1220"
            ctx.fillRect(0, 0, w, h)
            rect(-50, 38 + stackCam, 50, 52, "#1A2436")
            for (var sbi = 0; sbi < stackBlocks.length; sbi++) {
                var blk = stackBlocks[sbi]
                var btop = 38 - (sbi + 1) * 7 + stackCam
                if (btop > 52) continue
                rr(blk.x - blk.w / 2, btop, blk.x + blk.w / 2,
                   btop + 6.4, 1.2,
                   stackColors[sbi % stackColors.length])
            }
            for (var sfi = 0; sfi < stackFalling.length; sfi++) {
                var fall = stackFalling[sfi]
                rr(fall.x - fall.w / 2, fall.y, fall.x + fall.w / 2,
                   fall.y + 6.4, 1.2, "#546E7A")
            }
            if (state !== "over") {
                var moveTop = 38 - (stackBlocks.length + 1) * 7
                              + stackCam
                rr(stackX - stackW / 2, moveTop, stackX + stackW / 2,
                   moveTop + 6.4, 1.2,
                   stackColors[stackBlocks.length
                               % stackColors.length])
            }
            text(String(score), 0, -38, 9, "#FFFFFF", "center", true)
            if (stackFlashTimer > 0)
                text(qsTr("Perfect!"), 0, -26, 7, "#FFD54F",
                     "center", true)
            if (state === "ready")
                text(qsTr("Tap to drop · tap to start"), 0, 14, 4.8,
                     "#90CAF9", "center", false)
        } else if (currentGame === "dodge") {
            ctx.fillStyle = "#101820"
            ctx.fillRect(0, 0, w, h)
            rect(-41, -52, 41, 52, "#232B33")
            rect(-41, -52, -39, 52, "#FFCA28")
            rect(39, -52, 41, 52, "#FFCA28")
            for (var laneLine = -1; laneLine <= 1; laneLine += 2) {
                for (var dashY = -56 + dodgeScroll; dashY < 52;
                        dashY += 14)
                    rect(laneLine * 13 - 0.6, dashY,
                         laneLine * 13 + 0.6, dashY + 7, "#CFD8DC")
            }
            function car(cxCar, cyCar, color, isPlayer) {
                rr(cxCar - 6, cyCar - 8, cxCar + 6, cyCar + 8, 2.4,
                   color)
                rr(cxCar - 4.4, cyCar - 3.4, cxCar + 4.4, cyCar + 2.6,
                   1.6, "#10202E")
                circle(cxCar - 6, cyCar - 5, 1.5, "#14181C")
                circle(cxCar + 6, cyCar - 5, 1.5, "#14181C")
                circle(cxCar - 6, cyCar + 5, 1.5, "#14181C")
                circle(cxCar + 6, cyCar + 5, 1.5, "#14181C")
                if (isPlayer) {
                    circle(cxCar - 3.6, cyCar - 7.2, 1.2, "#FFF9C4")
                    circle(cxCar + 3.6, cyCar - 7.2, 1.2, "#FFF9C4")
                } else {
                    circle(cxCar - 3.6, cyCar + 7.2, 1.2, "#EF5350")
                    circle(cxCar + 3.6, cyCar + 7.2, 1.2, "#EF5350")
                }
            }
            for (var tci = 0; tci < traffic.length; tci++) {
                var tcar = traffic[tci]
                car(tcar.x, tcar.y, trafficColors[tcar.color], false)
            }
            if (state !== "over")
                car(dodgeX, 30, "#42A5F5", true)
            text(String(score), 0, -40, 8, "#FFFFFF", "center", true)
            if (state === "ready")
                text(qsTr("Swipe or tap sides · tap to start"), 0, 8,
                     4.8, "#B0BEC5", "center", false)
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
            text(gameOverTitle(), 0, -11, 8, "#FFFFFF", "center", true)
            text(String(score), 0, 2, 13, "#FFD54F", "center", true)
            text(qsTr("Best %1").arg(Math.max(bestFor(currentGame), score)),
                 0, 9.5, 5, "#B0B0C0", "center", false)
            text(qsTr("tap to retry"), 0, 16.5, 4.6, "#8E8EA8",
                 "center", false)
        }
    }
    function gameOverTitle() {
        if (currentGame === "tap" || currentGame === "whack"
                || currentGame === "catch" || currentGame === "slice")
            return qsTr("Time!")
        if (currentGame === "reaction")
            return qsTr("Done!")
        if (currentGame === "numbers")
            return numNext > 16 ? qsTr("Cleared!") : qsTr("Time!")
        if (currentGame === "pairs")
            return pairFound >= 6 ? qsTr("Cleared!") : qsTr("Time!")
        if (currentGame === "pong")
            return score >= 5 ? qsTr("You win!") : qsTr("Game over")
        if (currentGame === "mines" && minesWon)
            return qsTr("Cleared!")
        return qsTr("Game over")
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
                    ListItem {
                        title: qsTr("Multiplayer")
                        iconName: "ios-people-outline"
                        onClicked: {
                            app.statusMsg = ""
                            if (app.ensureNet())
                                app.pushPage(mpPage, "mp")
                        }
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
                    Item { width: parent.width; height: parent.width * 0.2 }
                }
            }
        }
    }

    Component {
        id: mpPage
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
                text: qsTr("Multiplayer")
                z: 5
            }
            Flickable {
                anchors.fill: parent
                contentHeight: mpColumn.height
                clip: true
                Column {
                    id: mpColumn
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
                    ListItem {
                        title: qsTr("Host game")
                        iconName: "ios-add-circle-outline"
                        onClicked: app.pushPage(hostPickPage, "pick")
                    }
                    Label {
                        width: parent.width
                        horizontalAlignment: Text.AlignHCenter
                        color: "#8e8e8e"
                        font.pixelSize: Dims.l(6)
                        text: qsTr("Bluetooth · nearby watches")
                    }
                    ListItem {
                        title: qsTr("Join game")
                        iconName: "ios-log-in"
                        onClicked: {
                            app.statusMsg = ""
                            net.startDiscovery()
                            app.pushPage(discoveryPage, "discovery")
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
                            visible: app.isRaceGame(modelData.id)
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
                        visible: net.hosts.length === 0
                        text: net.discovering
                              ? qsTr("Searching nearby…")
                              : qsTr("No hosts found")
                    }
                    Repeater {
                        model: net.hosts
                        delegate: ListItem {
                            title: modelData.name
                            iconName: "ios-bluetooth-outline"
                            onClicked: app.joinRoom(modelData)
                        }
                    }
                    ListItem {
                        title: qsTr("Search again")
                        iconName: "ios-bluetooth-outline"
                        visible: !net.discovering
                        onClicked: net.startDiscovery()
                    }
                    ListItem {
                        title: qsTr("Back")
                        iconName: "ios-arrow-back"
                        onClicked: {
                            net.stopDiscovery()
                            app.popPage()
                        }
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
                text: app.room === "" ? qsTr("Joining…")
                                      : qsTr("Room %1").arg(app.room)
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
                        text: (app.roomGame === "" ? qsTr("Bluetooth")
                                : app.gameName(app.roomGame)) + " · "
                              + app.players.length + "/6"
                              + (app.isHost
                                 ? " · " + qsTr("nearby watches can join")
                                 : app.welcomed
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
                    app.pressUX = ux
                    app.pressUY = uy
                    app.pressMoved = false
                    app.pressActed = false
                    app.gameTap(ux, uy)
                }
                onPositionChanged: function (mouse) {
                    if (!pressed) return
                    var u = Math.min(width, height) / 100
                    var ux = (mouse.x - width / 2) / u
                    var uy = (mouse.y - height / 2) / u
                    var dx = ux - app.pressUX, dy = uy - app.pressUY
                    if (dx * dx + dy * dy > 36) app.pressMoved = true
                    app.gameDrag(ux, uy)
                }
                onReleased: function (mouse) {
                    var u = Math.min(width, height) / 100
                    app.gameRelease((mouse.x - width / 2) / u,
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
