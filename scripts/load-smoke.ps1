param(
    [int]$Port = 9000,
    [int[]]$ClientCounts = @(5, 10, 20, 50)
)

$ErrorActionPreference = 'Stop'

$source = @'
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Globalization;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

public static class SmartChatLoadSmoke {
    public static string Run(int port, int[] counts) {
        using (var warm = new TcpClient()) {
            warm.Connect("127.0.0.1", port);
            var stream = warm.GetStream(); stream.ReadTimeout = 5000;
            byte[] ping = Encoding.UTF8.GetBytes("{\"v\":1,\"type\":\"PING\",\"requestId\":\"warmup\",\"payload\":{}}\n");
            stream.Write(ping, 0, ping.Length); stream.Flush();
            var line = new List<byte>(); int value;
            while ((value = stream.ReadByte()) >= 0 && value != 10) line.Add((byte)value);
            if (!Encoding.UTF8.GetString(line.ToArray()).Contains("\"type\":\"PONG\""))
                throw new InvalidOperationException("warm-up PING did not receive PONG");
        }
        var results = new List<string>();
        foreach (var count in counts) {
            var ready = new CountdownEvent(count);
            var start = new ManualResetEventSlim(false);
            var latencies = new ConcurrentBag<double>();
            var errors = new ConcurrentBag<string>();
            var tasks = Enumerable.Range(0, count).Select(index => Task.Factory.StartNew(() => {
                ready.Signal();
                if (!start.Wait(TimeSpan.FromSeconds(10))) { errors.Add("start barrier timeout"); return; }
                long began = Stopwatch.GetTimestamp();
                try {
                    using (var client = new TcpClient()) {
                        var connect = client.ConnectAsync("127.0.0.1", port);
                        if (!connect.Wait(TimeSpan.FromSeconds(5))) throw new TimeoutException("connect timeout");
                        var stream = client.GetStream(); stream.ReadTimeout = 5000;
                        string request = "{\"v\":1,\"type\":\"PING\",\"requestId\":\"load-" + count + "-" + index + "\",\"payload\":{}}\n";
                        byte[] bytes = Encoding.UTF8.GetBytes(request); stream.Write(bytes, 0, bytes.Length); stream.Flush();
                        var response = new List<byte>(); int value;
                        while ((value = stream.ReadByte()) >= 0 && value != 10) response.Add((byte)value);
                        if (value < 0) throw new InvalidOperationException("connection closed before response");
                        string responseText = Encoding.UTF8.GetString(response.ToArray());
                        if (!responseText.Contains("\"type\":\"PONG\""))
                            throw new InvalidOperationException("server did not return PONG: " + responseText);
                    }
                    latencies.Add((Stopwatch.GetTimestamp() - began) * 1000.0 / Stopwatch.Frequency);
                } catch (Exception error) { errors.Add(error.GetBaseException().Message); }
            }, CancellationToken.None, TaskCreationOptions.LongRunning, TaskScheduler.Default)).ToArray();
            if (!ready.Wait(TimeSpan.FromSeconds(10))) throw new TimeoutException("clients did not reach start barrier");
            var total = Stopwatch.StartNew(); start.Set();
            if (!Task.WaitAll(tasks, TimeSpan.FromSeconds(15))) throw new TimeoutException("load wave timed out");
            total.Stop();
            var sorted = latencies.OrderBy(x => x).ToArray();
            double p50 = sorted.Length == 0 ? 0 : sorted[(int)Math.Ceiling(sorted.Length * 0.50) - 1];
            double p95 = sorted.Length == 0 ? 0 : sorted[(int)Math.Ceiling(sorted.Length * 0.95) - 1];
            results.Add("{\"clients\":" + count + ",\"success\":" + sorted.Length + ",\"failed\":" + errors.Count +
                ",\"p50Ms\":" + Math.Round(p50, 2).ToString(CultureInfo.InvariantCulture) +
                ",\"p95Ms\":" + Math.Round(p95, 2).ToString(CultureInfo.InvariantCulture) +
                ",\"waveMs\":" + Math.Round(total.Elapsed.TotalMilliseconds, 2).ToString(CultureInfo.InvariantCulture) + "}");
            ready.Dispose(); start.Dispose();
        }
        return "{\"host\":\"127.0.0.1\",\"port\":" + port + ",\"protocol\":\"TCP NDJSON PING/PONG\",\"runtime\":\"" +
            Environment.Version + "\",\"results\":[" + string.Join(",", results) + "]}";
    }
}
'@

if (-not ('SmartChatLoadSmoke' -as [type])) {
    Add-Type -TypeDefinition $source -Language CSharp
}
try {
    [SmartChatLoadSmoke]::Run($Port, $ClientCounts)
} catch {
    Write-Error "Load smoke failed: $($_.Exception.GetBaseException().Message). Ensure the Java server is running on port $Port."
    exit 1
}
