import java.io.*;
import java.net.*;
import java.util.*;

/**
 * 클라이언트 GUI 확인용 임시 서버. 팀원의 실제 서버와는 별개이다.
 * 기존 /JOIN, /TURN, /WORD, /QUIT 및 테스트용 /PLAYERS를 UTF 방식으로 송수신한다.
 * 사전 검사, 모드별 판정, 시간 초과 및 정식 승패 판정은 구현하지 않는다.
 */
public class TestServer {
    private static final int PORT = 30000;
    private static final List<Player> players = new ArrayList<>();
    private static final Set<String> used = new HashSet<>();
    private static int turn = 0, nextId = 1;
    private static String lastWord = "";

    public static void main(String[] args) {
        // 내 컴퓨터에서만 접속할 수 있도록 loopback 주소에 바인딩한다.
        try (ServerSocket server = new ServerSocket(PORT, 50,
                InetAddress.getByName("127.0.0.1"))) {
            System.out.println("GUI 테스트 서버 실행 중: " + PORT);
            while (true) {
                Socket socket = server.accept();
                new Thread(() -> serve(socket)).start();
            }
        } catch (IOException e) {
            System.out.println("서버 오류: " + e.getMessage());
        }
    }

    private static void serve(Socket socket) {
        Player player = null;
        try (Socket s = socket) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            player = new Player(new DataOutputStream(s.getOutputStream()));
            while (true) {
                String msg = in.readUTF().trim();
                if (msg.equals("/QUIT")) break;
                // 참가자 목록, 현재 단어와 차례는 여러 스레드가 공유하므로 동기화한다.
                synchronized (TestServer.class) {
                    if (msg.startsWith("/JOIN ") && player.name == null) {
                        join(player, msg.substring(6).trim());
                    } else if (msg.startsWith("/WORD ") && player.name != null) {
                        word(player, msg.substring(6).trim());
                    }
                }
            }
        } catch (IOException e) {
            System.out.println("연결 종료: " + e.getMessage());
        } finally {
            if (player != null) leave(player);
        }
    }

    private static void join(Player p, String name) throws IOException {
        if (name.length() < 2 || name.length() > 10 || name.matches(".*\\s+.*")) {
            p.send("/JOIN_FAIL INVALID_NAME"); return;
        }
        for (Player other : players) {
            if (name.equals(other.name)) {
                p.send("/JOIN_FAIL DUPLICATE_NAME"); return;
            }
        }
        if (players.size() >= 4) { p.send("/JOIN_FAIL ROOM_FULL"); return; }
        p.send("/JOIN_OK " + nextId++);
        p.name = name;
        players.add(p);
        System.out.println(name + " 입장 (" + players.size() + "명)");
        announcePlayers();
        announceTurn();
    }

    private static void word(Player p, String word) throws IOException {
        if (players.isEmpty() || players.get(turn) != p) {
            p.send("/WORD_FAIL NOT_YOUR_TURN"); return;
        }
        if (word.length() < 2) { p.send("/WORD_FAIL TOO_SHORT"); return; }
        if (!word.matches("[가-힣]+")) { p.send("/WORD_FAIL NOT_IN_DICT"); return; }
        if (!lastWord.isEmpty() && word.charAt(0) != lastWord.charAt(lastWord.length()-1)) {
            p.send("/WORD_FAIL WRONG_START"); return;
        }
        if (!used.add(word)) { p.send("/WORD_FAIL ALREADY_USED"); return; }
        lastWord = word;
        broadcast("/WORD_OK " + p.name + " " + word);
        turn = (turn + 1) % players.size();
        announceTurn();
    }

    private static synchronized void leave(Player p) {
        int index = players.indexOf(p);
        if (index < 0) return;
        players.remove(index);
        if (players.isEmpty()) {
            turn = 0; lastWord = ""; used.clear();
        } else {
            if (index < turn) turn--;
            if (turn >= players.size()) turn = 0;
            announcePlayers();
            announceTurn();
        }
        System.out.println(p.name + " 퇴장");
    }

    /** 입장/퇴장 직후 현재 참가자 전체 명단을 모두에게 전송한다. */
    private static void announcePlayers() {
        StringJoiner names = new StringJoiner(" ");
        for (Player p : players) names.add(p.name);
        broadcast("/PLAYERS " + names.toString());
    }

    private static void announceTurn() {
        if (players.isEmpty()) return;
        String msg = "/TURN " + players.get(turn).name;
        if (!lastWord.isEmpty()) msg += " " + lastWord.charAt(lastWord.length()-1);
        broadcast(msg);
    }

    private static void broadcast(String msg) {
        System.out.println(msg);
        for (Player p : players) {
            try { p.send(msg); }
            catch (IOException e) { System.out.println("전송 실패: " + p.name); }
        }
    }

    private static class Player {
        String name;
        final DataOutputStream out;
        Player(DataOutputStream out) { this.out = out; }
        void send(String msg) throws IOException { out.writeUTF(msg); out.flush(); }
    }
}
