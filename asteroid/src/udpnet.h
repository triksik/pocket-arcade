#ifndef UDPNET_H
#define UDPNET_H

#include <QObject>
#include <QString>

class QUdpSocket;

/*
 * Minimal UDP backend for the Pocket Arcade multiplayer protocol
 * (see ../../PROTOCOL.md). QML does all protocol logic; this class
 * only owns the socket so QML never has to.
 *
 * One socket bound to UDP 47474 with ShareAddress|ReuseAddressHint,
 * so the Wear OS and AsteroidOS builds (and multiple test instances
 * on one machine) can coexist. Broadcast goes to 255.255.255.255.
 */
class UdpNet : public QObject
{
    Q_OBJECT

public:
    explicit UdpNet(QObject *parent = nullptr);
    ~UdpNet() override;

    // Bind UDP 47474. Returns true if bound (or already bound).
    Q_INVOKABLE bool start();
    // Close the socket. Safe to call when not started.
    Q_INVOKABLE void stop();
    // Send one UTF-8 packet to 255.255.255.255:47474.
    // Auto-starts the socket if needed.
    Q_INVOKABLE void sendBroadcast(const QString &msg);
    // Send one UTF-8 packet to a unicast address (dotted IPv4).
    Q_INVOKABLE void sendTo(const QString &msg, const QString &address);

signals:
    // One received packet. fromAddress is the sender's dotted IPv4.
    void messageReceived(QString msg, QString fromAddress);

private slots:
    void onReadyRead();

private:
    QUdpSocket *m_socket;
    bool m_started = false;
};

#endif // UDPNET_H
