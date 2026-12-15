package com.smartchat.cli;

import com.google.gson.JsonObject;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.FrameReader;
import com.smartchat.protocol.JsonCodec;
import com.smartchat.protocol.MessageType;
import com.smartchat.protocol.ProtocolException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * CLI client TCP. Chạy: ChatClient [host] [port]
 * Lệnh: /register user pass, /auth user pass, /rooms, /create name, /join id, /leave, /history, /summary,
 * /translate messageId vi|en, /ping, /quit.
 */
public final class ChatClient {

    private static volatile long currentRoom = -1;

    private ChatClient() {
    }

    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 9000;

        try (Socket socket = new Socket(host, port)) {
            OutputStream out = socket.getOutputStream();
            Thread reader = new Thread(() -> readLoop(socket), "cli-reader");
            reader.setDaemon(true);
            reader.start();

            System.out.println("Đã kết nối " + host + ":" + port + ". Lệnh: /register user pass, /auth user pass, /rooms, /create name, /join id, /leave, /history, /summary, /translate messageId vi|en, /ping, /quit");
            BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String line;
            while ((line = console.readLine()) != null) {
                line = line.strip();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.equals("/quit")) {
                    break;
                }
                Envelope req = toRequest(line);
                if (req != null) {
                    out.write((JsonCodec.encode(req) + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
        }
    }

    private static Envelope toRequest(String line) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        JsonObject p = new JsonObject();
        if (line.startsWith("/auth ") || line.startsWith("/register ")) {
            String[] parts = line.split("\\s+");
            if (parts.length < 3) { System.out.println("Cần username và mật khẩu."); return null; }
            p.addProperty("username", parts[1]);
            p.addProperty("password", parts[2]);
            return Envelope.request(line.startsWith("/register ") ? MessageType.REGISTER : MessageType.AUTH, id, null, p);
        }
        if (line.equals("/rooms")) return Envelope.request(MessageType.LIST_ROOMS, id, null, p);
        if (line.startsWith("/create ")) { p.addProperty("name", line.substring(8).strip()); return Envelope.request(MessageType.CREATE_ROOM, id, null, p); }
        if (line.equals("/leave")) {
            if (currentRoom < 1) return null;
            long leaving = currentRoom; currentRoom = -1;
            return Envelope.request(MessageType.LEAVE_ROOM, id, leaving, p);
        }
        if (line.equals("/history")) { p.addProperty("limit", 30); return currentRoom > 0 ? Envelope.request(MessageType.HISTORY, id, currentRoom, p) : null; }
        if (line.equals("/summary")) {
            if (currentRoom < 1) { System.out.println("Hãy /join phòng trước."); return null; }
            return Envelope.request(MessageType.SUMMARY, id, currentRoom, p);
        }
        if (line.startsWith("/translate ")) {
            if (currentRoom < 1) { System.out.println("Hãy /join phòng trước."); return null; }
            String[] parts = line.split("\\s+");
            if (parts.length != 3 || !(parts[2].equals("vi") || parts[2].equals("en"))) {
                System.out.println("Cú pháp: /translate messageId vi|en"); return null;
            }
            try { p.addProperty("messageId", Long.parseLong(parts[1])); }
            catch (NumberFormatException e) { System.out.println("messageId không hợp lệ"); return null; }
            p.addProperty("targetLanguage", parts[2]);
            return Envelope.request(MessageType.TRANSLATE, id, currentRoom, p);
        }
        if (line.startsWith("/join ")) {
            Long room = parseRoom(line);
            if (room != null) currentRoom = room;
            return room == null ? null : Envelope.request(MessageType.JOIN_ROOM, id, room, p);
        }
        if (line.startsWith("/room ")) {
            Long r = parseRoom(line);
            if (r != null) {
                currentRoom = r;
                System.out.println("Phòng hiện tại: " + r);
            }
            return null;
        }
        if (line.equals("/ping")) {
            return Envelope.request(MessageType.PING, id, null, p);
        }
        if (currentRoom < 1) { System.out.println("Hãy /join id hoặc /create name trước."); return null; }
        p.addProperty("content", line);
        return Envelope.request(MessageType.CHAT, id, currentRoom, p);
    }

    private static Long parseRoom(String line) {
        try {
            return Long.parseLong(line.split("\\s+")[1]);
        } catch (RuntimeException e) {
            System.out.println("roomId không hợp lệ");
            return null;
        }
    }

    private static void readLoop(Socket socket) {
        try {
            FrameReader frames = new FrameReader(socket.getInputStream(), 1024 * 1024);
            String frame;
            while ((frame = frames.readFrame()) != null) {
                try {
                    print(JsonCodec.decodeAny(frame));
                } catch (ProtocolException e) {
                    System.out.println("[?] gói tin lạ: " + frame);
                }
            }
        } catch (IOException | ProtocolException e) {
            // kết nối kết thúc
        }
        System.out.println("== Mất kết nối tới server ==");
        System.exit(0);
    }

    private static void print(Envelope e) {
        switch (e.type()) {
            case MESSAGE -> System.out.println("[phòng " + e.roomId() + "] "
                    + e.payloadString("senderName") + ": " + e.payloadString("content"));
            case ROOMS, HISTORY -> System.out.println("[" + e.type() + "] " + e.payload());
            case SUMMARY_RESULT -> System.out.println("[TÓM TẮT phòng " + e.roomId() + "] " + e.payloadString("text"));
            case TRANSLATION -> System.out.println("[BẢN DỊCH " + e.payloadString("targetLanguage") + " của #"
                    + e.payload().get("messageId") + "] " + e.payloadString("text"));
            case ERROR -> System.out.println("[LỖI " + e.payloadString("code") + "] " + e.payloadString("message"));
            default -> System.out.println("[" + e.type() + "] " + e.payload());
        }
    }
}
