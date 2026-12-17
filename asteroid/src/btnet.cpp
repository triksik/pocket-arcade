#include "btnet.h"

#include <QBluetoothAddress>
#include <QBluetoothDeviceDiscoveryAgent>
#include <QBluetoothDeviceInfo>
#include <QBluetoothLocalDevice>
#include <QBluetoothServer>
#include <QBluetoothSocket>
#include <QBluetoothUuid>
#include <QVariantMap>

namespace {
// Pocket Arcade RFCOMM service, see ../../PROTOCOL.md.
const QBluetoothUuid kServiceUuid(
    QStringLiteral("9f3a2c10-7b4e-4d5a-9c1e-706163617263"));
// 5 players + headroom so a 7th joiner can be told FULL, plus
// retries that connect before the old socket times out.
constexpr int kMaxClientSockets = 8;
} // namespace

BtNet::BtNet(QObject *parent)
    : QObject(parent)
    , m_local(new QBluetoothLocalDevice(this))
{
}

BtNet::~BtNet() = default;

bool BtNet::available() const
{
    return m_local->isValid();
}

bool BtNet::connected() const
{
    if (m_server)
        return true;
    return m_hostSocket
        && m_hostSocket->state() == QBluetoothSocket::SocketState::ConnectedState;
}

bool BtNet::host()
{
    stop();
    if (!available()) {
        emit errorOccurred(tr("Bluetooth unavailable"));
        return false;
    }
    m_local->powerOn();
    m_server = new QBluetoothServer(QBluetoothServiceInfo::RfcommProtocol, this);
    // Insecure: no pairing/bonding, like the Wear OS side.
    m_server->setSecurityFlags(QBluetooth::Security::NoSecurity);
    connect(m_server, &QBluetoothServer::newConnection,
            this, &BtNet::onNewConnection);
    const QBluetoothServiceInfo info =
        m_server->listen(kServiceUuid, QStringLiteral("PocketArcade"));
    if (!info.isValid()) {
        emit errorOccurred(tr("Could not start Bluetooth host"));
        delete m_server;
        m_server = nullptr;
        return false;
    }
    // Clients find us by scanning; be discoverable while hosting.
    m_local->setHostMode(QBluetoothLocalDevice::HostDiscoverable);
    m_madeDiscoverable = true;
    emit connectionChanged();
    return true;
}

void BtNet::join(const QString &address)
{
    stop();
    if (!available()) {
        emit errorOccurred(tr("Bluetooth unavailable"));
        return;
    }
    m_local->powerOn();
    m_hostSocket = new QBluetoothSocket(QBluetoothServiceInfo::RfcommProtocol, this);
    wireSocket(m_hostSocket);
    connect(m_hostSocket, &QBluetoothSocket::connected, this, [this]() {
        emit connectionChanged();
    });
    m_hostSocket->connectToService(QBluetoothAddress(address), kServiceUuid);
}

void BtNet::startDiscovery()
{
    if (!available()) {
        emit errorOccurred(tr("Bluetooth unavailable"));
        return;
    }
    m_local->powerOn();
    if (!m_agent) {
        m_agent = new QBluetoothDeviceDiscoveryAgent(this);
        connect(m_agent, &QBluetoothDeviceDiscoveryAgent::deviceDiscovered,
                this, &BtNet::onDeviceDiscovered);
        connect(m_agent, &QBluetoothDeviceDiscoveryAgent::deviceUpdated,
                this, [this](const QBluetoothDeviceInfo &info,
                             QBluetoothDeviceInfo::Fields) {
                    onDeviceDiscovered(info);
                });
        connect(m_agent, &QBluetoothDeviceDiscoveryAgent::finished,
                this, &BtNet::onDiscoveryFinished);
        connect(m_agent, &QBluetoothDeviceDiscoveryAgent::errorOccurred,
                this, &BtNet::onDiscoveryError);
    }
    m_hosts.clear();
    emit hostsChanged();
    setDiscovering(true);
    m_agent->start(QBluetoothDeviceDiscoveryAgent::ClassicMethod);
}

void BtNet::stopDiscovery()
{
    if (m_agent && m_agent->isActive())
        m_agent->stop();
    setDiscovering(false);
}

void BtNet::send(const QString &msg)
{
    const QByteArray line = msg.toUtf8() + '\n';
    if (m_server) {
        for (QBluetoothSocket *socket : m_clients) {
            if (socket->state() == QBluetoothSocket::SocketState::ConnectedState)
                socket->write(line);
        }
    } else if (m_hostSocket
               && m_hostSocket->state()
                      == QBluetoothSocket::SocketState::ConnectedState) {
        m_hostSocket->write(line);
    }
}

void BtNet::stop()
{
    stopDiscovery();
    for (QBluetoothSocket *socket : m_clients) {
        socket->disconnect(this);
        socket->close();
        socket->deleteLater();
    }
    m_clients.clear();
    if (m_hostSocket) {
        m_hostSocket->disconnect(this);
        m_hostSocket->close();
        m_hostSocket->deleteLater();
        m_hostSocket = nullptr;
    }
    if (m_server) {
        m_server->close();
        m_server->deleteLater();
        m_server = nullptr;
    }
    m_buffers.clear();
    if (m_madeDiscoverable && available())
        m_local->setHostMode(QBluetoothLocalDevice::HostConnectable);
    m_madeDiscoverable = false;
    emit connectionChanged();
}

void BtNet::wireSocket(QBluetoothSocket *socket)
{
    connect(socket, &QBluetoothSocket::readyRead,
            this, &BtNet::onSocketReadyRead);
    connect(socket, &QBluetoothSocket::disconnected,
            this, &BtNet::onSocketDisconnected);
    connect(socket, &QBluetoothSocket::errorOccurred,
            this, &BtNet::onSocketError);
}

void BtNet::onNewConnection()
{
    while (m_server && m_server->hasPendingConnections()) {
        QBluetoothSocket *socket = m_server->nextPendingConnection();
        if (!socket)
            continue;
        if (m_clients.size() >= kMaxClientSockets) {
            socket->close();
            socket->deleteLater();
            continue;
        }
        wireSocket(socket);
        m_clients.append(socket);
        emit clientConnected(socket->peerAddress().toString());
    }
}

void BtNet::onSocketReadyRead()
{
    QBluetoothSocket *socket = qobject_cast<QBluetoothSocket *>(sender());
    if (!socket)
        return;
    QByteArray &buffer = m_buffers[socket];
    buffer += socket->readAll();
    const QString from = socket->peerAddress().toString();
    int newline;
    while ((newline = buffer.indexOf('\n')) >= 0) {
        const QByteArray line = buffer.left(newline);
        buffer.remove(0, newline + 1);
        if (!line.isEmpty())
            emit messageReceived(QString::fromUtf8(line), from);
    }
    // A peer that never sends a newline must not grow us forever.
    if (buffer.size() > 8192)
        buffer.clear();
}

void BtNet::dropSocket(QBluetoothSocket *socket)
{
    const QString address = socket->peerAddress().toString();
    m_buffers.remove(socket);
    m_clients.removeAll(socket);
    if (socket == m_hostSocket)
        m_hostSocket = nullptr;
    socket->deleteLater();
    emit peerDisconnected(address);
    emit connectionChanged();
}

void BtNet::onSocketDisconnected()
{
    QBluetoothSocket *socket = qobject_cast<QBluetoothSocket *>(sender());
    if (socket)
        dropSocket(socket);
}

void BtNet::onSocketError()
{
    QBluetoothSocket *socket = qobject_cast<QBluetoothSocket *>(sender());
    if (!socket)
        return;
    emit errorOccurred(socket->errorString());
    // Connect failures surface as error without disconnected.
    if (socket == m_hostSocket
        && socket->state() != QBluetoothSocket::SocketState::ConnectedState)
        dropSocket(socket);
}

void BtNet::onDeviceDiscovered(const QBluetoothDeviceInfo &info)
{
    if (!info.isValid())
        return;
    // Only Pocket Arcade hosts. Classic discovery on BlueZ usually
    // fills serviceUuids from SDP; if a stack leaves it empty we
    // would hide real hosts, so named devices with no UUID list
    // are shown too and join() simply fails if it is not a host.
    const QList<QBluetoothUuid> uuids = info.serviceUuids();
    const bool isHost = uuids.contains(kServiceUuid);
    if (!isHost && !uuids.isEmpty())
        return;
    if (!isHost && info.name().isEmpty())
        return;
    const QString address = info.address().toString();
    for (int i = 0; i < m_hosts.size(); i++) {
        QVariantMap entry = m_hosts.at(i).toMap();
        if (entry.value(QStringLiteral("address")).toString() == address) {
            if (!info.name().isEmpty())
                entry[QStringLiteral("name")] = info.name();
            entry[QStringLiteral("isHost")] = isHost;
            m_hosts[i] = entry;
            emit hostsChanged();
            return;
        }
    }
    QVariantMap entry;
    entry[QStringLiteral("name")] = info.name().isEmpty()
        ? address : info.name();
    entry[QStringLiteral("address")] = address;
    entry[QStringLiteral("isHost")] = isHost;
    m_hosts.append(entry);
    emit hostsChanged();
}

void BtNet::onDiscoveryFinished()
{
    setDiscovering(false);
}

void BtNet::onDiscoveryError()
{
    setDiscovering(false);
    if (m_agent)
        emit errorOccurred(m_agent->errorString());
}

void BtNet::setDiscovering(bool on)
{
    if (m_discovering == on)
        return;
    m_discovering = on;
    emit discoveringChanged();
}
