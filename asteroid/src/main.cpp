/*
 * Pocket Arcade for AsteroidOS.
 *
 * Same shape as the other AsteroidOS apps: the whole UI/game logic
 * is QML (main.qml), C++ only registers the BtNet type used for
 * Bluetooth multiplayer (../../PROTOCOL.md) and hands over to
 * AsteroidApp::main.
 */

#include <asteroidapp.h>
#include <qqml.h>

#include "btnet.h"

int main(int argc, char *argv[])
{
    qmlRegisterType<BtNet>("org.asteroid.arcade", 1, 0, "BtNet");
    return AsteroidApp::main(argc, argv);
}
