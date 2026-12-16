/*
 * Pocket Arcade for AsteroidOS.
 *
 * Same shape as the other AsteroidOS apps: the whole UI/game logic
 * is QML (main.qml), C++ only registers the UdpNet type used for
 * LAN multiplayer (../../PROTOCOL.md) and hands over to
 * AsteroidApp::main.
 */

#include <asteroidapp.h>
#include <qqml.h>

#include "udpnet.h"

int main(int argc, char *argv[])
{
    qmlRegisterType<UdpNet>("org.asteroid.arcade", 1, 0, "UdpNet");
    return AsteroidApp::main(argc, argv);
}
