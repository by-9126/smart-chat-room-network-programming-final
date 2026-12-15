package com.smartchat;

import com.smartchat.ai.AiClient;
import com.smartchat.config.Config;
import com.smartchat.core.BroadcastManager;
import com.smartchat.core.ChatService;
import com.smartchat.core.SessionRegistry;
import com.smartchat.dao.ConnectionFactory;
import com.smartchat.dao.SchemaInitializer;
import com.smartchat.dao.UserDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.MessageDao;
import com.smartchat.transport.http.StaticWebServer;
import com.smartchat.transport.ws.WebSocketServerAdapter;
import com.smartchat.transport.tcp.TcpServer;
import com.smartchat.transport.udp.UdpHeartbeatSender;

import java.util.concurrent.CountDownLatch;

public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.load();

        ConnectionFactory db = new ConnectionFactory(config);
        try {
            SchemaInitializer.init(db);
            System.out.println("[DB] Kết nối MySQL OK, schema sẵn sàng (" + db.databaseName() + ")");
        } catch (Exception e) {
            System.err.println("[DB] Không khởi tạo được MySQL: " + e.getMessage());
            System.err.println("     Kiểm tra MySQL đã bật và DB_URL/DB_USER/DB_PASSWORD (.env hoặc biến môi trường).");
            System.exit(1);
        }

        SessionRegistry sessions = new SessionRegistry();
        BroadcastManager broadcast = new BroadcastManager();
        ChatService chat = new ChatService(sessions, broadcast, new UserDao(db), new RoomDao(db), new MessageDao(db),
                12, 5, 3, java.time.Duration.ofMinutes(1), config, new AiClient(config));
        TcpServer tcp = new TcpServer(config, chat);
        WebSocketServerAdapter ws = new WebSocketServerAdapter(config, chat);
        StaticWebServer web = new StaticWebServer(config);
        tcp.start();
        ws.start();
        web.start();
        UdpHeartbeatSender heartbeat = new UdpHeartbeatSender(config, chat, sessions,
                () -> tcp.activeConnections() + ws.activeConnections());
        heartbeat.start();

        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            tcp.stop();
            ws.stop(1000);
            web.stop();
            heartbeat.close();
            chat.close();
            stop.countDown();
        }, "shutdown"));
        stop.await();
    }
}
