using System.Net;
using System.Net.Sockets;
using System.Net.WebSockets;

internal sealed class WindowsRdpTunnelRelay
{
    private const int BufferSize = 32 * 1024;

    public async Task RunAsync(HttpContext context, IdentitySessionStore.Session session)
    {
        using var connectTimeout = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted);
        connectTimeout.CancelAfter(TimeSpan.FromSeconds(5));

        // The only RDP target is the Windows loopback listener. Never accept a target host or port from Android.
        using var rdpClient = new TcpClient(AddressFamily.InterNetwork);
        await rdpClient.ConnectAsync(IPAddress.Loopback, 3389, connectTimeout.Token);

        using var webSocket = await context.WebSockets.AcceptWebSocketAsync();
        using var relayCancellation = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted);
        var stream = rdpClient.GetStream();

        var inbound = PumpWebSocketToRdpAsync(webSocket, stream, relayCancellation.Token);
        var outbound = PumpRdpToWebSocketAsync(stream, webSocket, relayCancellation.Token);
        var leaseMonitor = MonitorSessionLeaseAsync(session, relayCancellation.Token);

        await Task.WhenAny(inbound, outbound, leaseMonitor);
        relayCancellation.Cancel();
        rdpClient.Close();

        try { await Task.WhenAll(inbound, outbound, leaseMonitor); }
        catch (OperationCanceledException) { }
        catch (IOException) { }
        catch (InvalidDataException) { }
        catch (WebSocketException) { }

        if (webSocket.State is WebSocketState.Open or WebSocketState.CloseReceived)
        {
            try
            {
                await webSocket.CloseOutputAsync(
                    WebSocketCloseStatus.NormalClosure,
                    "INFINITY remote session closed",
                    CancellationToken.None);
            }
            catch (WebSocketException) { }
        }
    }

    private static async Task MonitorSessionLeaseAsync(
        IdentitySessionStore.Session session,
        CancellationToken cancellationToken)
    {
        while (!cancellationToken.IsCancellationRequested)
        {
            if (session.IsExpired) return;
            await Task.Delay(TimeSpan.FromMilliseconds(500), cancellationToken);
        }
    }

    private static async Task PumpWebSocketToRdpAsync(
        WebSocket webSocket,
        NetworkStream rdpStream,
        CancellationToken cancellationToken)
    {
        var buffer = new byte[BufferSize];
        while (!cancellationToken.IsCancellationRequested)
        {
            var result = await webSocket.ReceiveAsync(buffer.AsMemory(), cancellationToken);
            if (result.MessageType == WebSocketMessageType.Close) return;
            if (result.MessageType != WebSocketMessageType.Binary)
                throw new InvalidDataException("INFINITY RDP tunnel accepts binary frames only.");
            if (result.Count > 0)
                await rdpStream.WriteAsync(buffer.AsMemory(0, result.Count), cancellationToken);
            // WebSocket fragmentation is intentionally flattened into the TCP byte stream.
        }
    }

    private static async Task PumpRdpToWebSocketAsync(
        NetworkStream rdpStream,
        WebSocket webSocket,
        CancellationToken cancellationToken)
    {
        var buffer = new byte[BufferSize];
        while (!cancellationToken.IsCancellationRequested)
        {
            var count = await rdpStream.ReadAsync(buffer.AsMemory(), cancellationToken);
            if (count <= 0) return;
            await webSocket.SendAsync(
                buffer.AsMemory(0, count),
                WebSocketMessageType.Binary,
                endOfMessage: true,
                cancellationToken: cancellationToken);
        }
    }
}

internal static class RemoteDesktopPolicy
{
    // Hard-disabled until the Windows relay, capability authorization, Android transport
    // lifecycle and separately authorized physical acceptance are all complete.
    public static readonly bool Enabled = false;
}
