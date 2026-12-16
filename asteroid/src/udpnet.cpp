#include "udpnet.h"

#include <QHostAddress>
#include <QUdpSocket>

#ifdef Q_OS_LINUX
#include <sys/socket.h>
#endif

namespace {
constexpr quint16 kPort = 47474; // PA1 protocol port, see ../../PROTOCOL.md
}

UdpNet::UdpNet(QObject *parent)
    : QObject(parent)
    , m_socket(new QUdpSocket(this))
{
    connect(m_socket, &QUdpSocket::readyRead, this, &UdpNet::onReadyRead);
}

UdpNet::~UdpNet() = default;

bool UdpNet::start()
{
    if (m_started)
        return true;
    // AnyIPv4 + ShareAddress|ReuseAddressHint: discovery broadcast
    // reaches us, and another instance on the same host (desktop
    // testing) does not make the bind fail.
    if (!m_socket->bind(QHostAddress::AnyIPv4, kPort,
                        QUdpSocket::ShareAddress | QUdpSocket::ReuseAddressHint)) {
        return false;
    }
#ifdef Q_OS_LINUX
    // Linux requires SO_BROADCAST before sending to 255.255.255.255.
    // Qt does not expose it, so set it on the raw descriptor.
    const int on = 1;
    setsockopt(static_cast<int>(m_socket->socketDescriptor()),
               SOL_SOCKET, SO_BROADCAST, &on, sizeof(on));
#endif
    m_started = true;
    return true;
}

void UdpNet::stop()
{
    if (!m_started)
        return;
    m_socket->close();
    m_started = false;
}

void UdpNet::sendBroadcast(const QString &msg)
{
    if (!start())
        return;
    m_socket->writeDatagram(msg.toUtf8(), QHostAddress::Broadcast, kPort);
}

void UdpNet::sendTo(const QString &msg, const QString &address)
{
    if (!start())
        return;
    const QHostAddress target(address);
    if (target.isNull())
        return;
    m_socket->writeDatagram(msg.toUtf8(), target, kPort);
}

void UdpNet::onReadyRead()
{
    while (m_socket->hasPendingDatagrams()) {
        QByteArray datagram;
        datagram.resize(static_cast<int>(m_socket->pendingDatagramSize()));
        QHostAddress sender;
        quint16 senderPort = 0;
        const qint64 read = m_socket->readDatagram(datagram.data(), datagram.size(),
                                                   &sender, &senderPort);
        if (read < 0)
            continue;
        datagram.resize(static_cast<int>(read));
        emit messageReceived(QString::fromUtf8(datagram), sender.toString());
    }
}
