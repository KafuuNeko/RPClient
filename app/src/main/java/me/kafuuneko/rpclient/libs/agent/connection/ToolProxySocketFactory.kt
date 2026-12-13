package me.kafuuneko.rpclient.libs.agent.connection

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * 把 OkHttp 已校验的 DNS 地址交给系统代理，TLS 握手和 Host 仍使用原域名。
 * - HTTP 代理使用数字地址建立 CONNECT 隧道，防止代理重新解析域名。
 * - SOCKS 使用同一已解析端点；调用取消直接关闭底层 socket。
 */
internal class ToolProxySocketFactory(private val mProxy: Proxy) : SocketFactory() {
    /**
     * 创建延迟连接的代理套接字，实际目标由调用方在连接时指定。
     * @return 使用系统代理的未连接套接字。
     * @throws IOException 系统代理地址无效时抛出。
     */
    override fun createSocket(): Socket {
        // SOCKS 可直接交由系统实现，HTTP 代理需要在连接时建立隧道。
        val proxyAddress =
            mProxy.address() as? InetSocketAddress ?: throw IOException("Invalid proxy address")
        if (mProxy.type() == Proxy.Type.SOCKS) return Socket(mProxy)
        return object : Socket(Proxy.NO_PROXY) {
            /**
             * 使用已解析的目标地址建立代理隧道。
             * @param endpoint 已校验的目标端点。
             * @param timeout 连接与隧道握手的超时时间，单位为毫秒。
             * @throws IOException 目标地址无效或代理握手失败时抛出。
             */
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val target =
                    endpoint as? InetSocketAddress ?: throw IOException("Invalid proxy target")
                val address =
                    target.address?.hostAddress ?: throw IOException("Missing resolved address")
                val authority = (if (':' in address) "[$address]" else address) + ":" + target.port
                // Android 可能以未解析地址提供系统代理，普通 Socket 需要已解析的连接端点。
                val proxyEndpoint = if (proxyAddress.isUnresolved) {
                    InetSocketAddress(
                        InetAddress.getByName(proxyAddress.hostString),
                        proxyAddress.port
                    )
                } else {
                    proxyAddress
                }
                // 不将域名、URL、认证或自定义头交给代理重新解释。
                super.connect(proxyEndpoint, timeout)
                val previousTimeout = soTimeout
                try {
                    soTimeout = timeout
                    getOutputStream().apply {
                        write(
                            "CONNECT $authority HTTP/1.1\r\nHost: $authority\r\n\r\n".toByteArray(
                                Charsets.US_ASCII
                            )
                        )
                        flush()
                    }
                    readTunnelResponse()
                } catch (error: IOException) {
                    close()
                    throw error
                } finally {
                    if (!isClosed) soTimeout = previousTimeout
                }
            }
        }

    }

    /** 只读取代理响应头，避免预读隧道正文并限制异常响应的内存占用。 */
    private fun Socket.readTunnelResponse() {
        // 逐字节读到代理响应头结束，不能预读隧道内的协议数据。
        val stream = getInputStream()
        val header = StringBuilder()
        while (header.length < 8192) {
            val byte = stream.read()
            if (byte < 0) break
            header.append(byte.toChar())
            if (header.endsWith("\r\n\r\n")) {
                val status = header.toString().substringBefore("\r\n").split(' ')
                if (status.firstOrNull() in setOf("HTTP/1.0", "HTTP/1.1") && status.getOrNull(1)
                        ?.toIntOrNull() in 200..299
                ) return
                break
            }
        }
        throw IOException("Proxy tunnel failed")
    }

    /**
     * 在本机解析域名后通过代理连接。
     * @param host 目标主机名。
     * @param port 目标端口。
     * @return 已连接的代理套接字。
     * @throws IOException 域名解析或连接失败时抛出。
     */
    override fun createSocket(host: String, port: Int): Socket =
        createSocket(InetAddress.getByName(host), port)

    /**
     * 通过代理连接指定的网络地址。
     * @param address 已解析的目标地址。
     * @param port 目标端口。
     * @return 已连接的代理套接字。
     * @throws IOException 连接失败时抛出。
     */
    override fun createSocket(address: InetAddress, port: Int): Socket = createSocket().apply {
        connect(InetSocketAddress(address, port))
    }

    /**
     * 在本机解析域名并从指定本地端点发起连接。
     * @param host 目标主机名。
     * @param port 目标端口。
     * @param local 本地绑定地址。
     * @param localPort 本地绑定端口。
     * @return 已绑定并连接的代理套接字。
     * @throws IOException 域名解析、绑定或连接失败时抛出。
     */
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
        createSocket(InetAddress.getByName(host), port, local, localPort)

    /**
     * 绑定本地端点后通过代理连接已解析的目标。
     * @param address 已解析的目标地址。
     * @param port 目标端口。
     * @param local 本地绑定地址。
     * @param localPort 本地绑定端口。
     * @return 已绑定并连接的代理套接字。
     * @throws IOException 绑定或连接失败时抛出。
     */
    override fun createSocket(
        address: InetAddress,
        port: Int,
        local: InetAddress,
        localPort: Int
    ): Socket =
        createSocket().apply {
            bind(InetSocketAddress(local, localPort))
            connect(InetSocketAddress(address, port))
        }
}
