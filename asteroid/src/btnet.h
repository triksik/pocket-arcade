#ifndef BTNET_H
#define BTNET_H

#include <QHash>
#include <QList>
#include <QObject>
#include <QString>
#include <QVariantList>

class QBluetoothDeviceDiscoveryAgent;
class QBluetoothDeviceInfo;
class QBluetoothLocalDevice;
class QBluetoothServer;
class QBluetoothSocket;

/*
 * Bluetooth Classic RFCOMM backend for the Pocket Arcade
 * multiplayer protocol (see ../../PROTOCOL.md). Local only:
 * no Wi-Fi, no server. QML does all PA1 protocol logic; this
 * class only owns the Bluetooth sockets.
 *
 * Host: insecure RFCOMM server on the Pocket Arcade service UUID,
 * discoverable while hosting, accepts client sockets (extra ones
 * beyond the 6-player cap are accepted briefly so QML can answer
 * FULL). Client: discovery lists nearby devices advertising the
 * service UUID, join() connects to one host.
 *
 * Routing lives here: send() writes one newline-terminated line
 * to every client socket when hosting, or to the host socket when
 * joined. Incoming bytes are buffered per socket and emitted as
 * complete lines via messageReceived().
 */
class BtNet : public QObject
{
    Q_OBJECT
    Q_PROPERTY(bool available READ available NOTIFY connectionChanged)
    Q_PROPERTY(bool connected READ connected NOTIFY connectionChanged)
    Q_PROPERTY(bool hosting READ hosting NOTIFY connectionChanged)
    Q_PROPERTY(bool discovering READ discovering NOTIFY discoveringChanged)
    Q_PROPERTY(QVariantList hosts READ hosts NOTIFY hostsChanged)

public:
    explicit BtNet(QObject *parent = nullptr);
    ~BtNet() override;

    bool available() const;
    bool connected() const;
    bool hosting() const { return m_server != nullptr; }
    bool discovering() const { return m_discovering; }
    QVariantList hosts() const { return m_hosts; }

    // Start hosting: RFCOMM server + discoverable. False if
    // Bluetooth is unavailable or listen() fails.
    Q_INVOKABLE bool host();
    // Connect to a discovered host by Bluetooth address string.
    Q_INVOKABLE void join(const QString &address);
    Q_INVOKABLE void startDiscovery();
    Q_INVOKABLE void stopDiscovery();
    // Send one PA1 line (newline framing added here).
    Q_INVOKABLE void send(const QString &msg);
    // Close server, sockets and discovery; restore connectable.
    Q_INVOKABLE void stop();

signals:
    // One complete PA1 line; fromAddress is the peer's Bluetooth
    // address (host side: which client sent it).
    void messageReceived(QString msg, QString fromAddress);
    void connectionChanged();
    void discoveringChanged();
    void hostsChanged();
    void errorOccurred(QString message);
    // A peer socket went away (host: a client; client: the host).
    void peerDisconnected(QString address);
    // Host side: a new client socket connected. QML answers with
    // ANNOUNCE/ROSTER so the joiner learns the room code.
    void clientConnected(QString address);

private slots:
    void onNewConnection();
    void onSocketReadyRead();
    void onSocketDisconnected();
    void onSocketError();
    void onDeviceDiscovered(const QBluetoothDeviceInfo &info);
    void onDiscoveryFinished();
    void onDiscoveryError();

private:
    void wireSocket(QBluetoothSocket *socket);
    void dropSocket(QBluetoothSocket *socket);
    void setDiscovering(bool on);

    QBluetoothLocalDevice *m_local = nullptr;
    QBluetoothServer *m_server = nullptr;
    QBluetoothSocket *m_hostSocket = nullptr; // client role
    QList<QBluetoothSocket *> m_clients;       // host role
    QHash<QBluetoothSocket *, QByteArray> m_buffers;
    QBluetoothDeviceDiscoveryAgent *m_agent = nullptr;
    QVariantList m_hosts;
    bool m_discovering = false;
    bool m_madeDiscoverable = false;
};

#endif // BTNET_H
