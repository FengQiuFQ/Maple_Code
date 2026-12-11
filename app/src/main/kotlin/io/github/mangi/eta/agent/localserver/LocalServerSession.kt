package io.github.mangi.eta.agent.localserver

import io.github.mangi.eta.agent.runtime.AgentRunController
import java.net.Socket
import java.security.MessageDigest

/** 一次服务启动拥有的连接与请求；停止后新接入的连接也立即关闭。 */
internal class LocalServerSession(private val token: String) {
    class Connection(val socket: Socket) {
        val controller = AgentRunController()

        fun close() {
            controller.cancel()
            runCatching { socket.close() }
        }
    }

    private val lock = Any()
    private var stopped = false
    private val connections = mutableSetOf<Connection>()

    fun accept(socket: Socket): Connection? {
        val connection = Connection(socket)
        synchronized(lock) {
            if (!stopped) {
                connections += connection
                return connection
            }
        }
        connection.close()
        return null
    }

    fun finish(connection: Connection) {
        synchronized(lock) { connections.remove(connection) }
        connection.close()
    }

    fun stop() {
        val pending = synchronized(lock) {
            stopped = true
            connections.toList().also { connections.clear() }
        }
        pending.forEach(Connection::close)
    }

    fun tokenMatches(candidate: String?): Boolean {
        if (token.isEmpty() || candidate.isNullOrEmpty()) return false
        return MessageDigest.isEqual(token.toByteArray(), candidate.toByteArray())
    }
}
