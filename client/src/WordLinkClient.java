import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/**
 * WordLink 클라이언트
 * 화면 구성과 서버 메시지를 처리한다.
 * 점수 계산 및 승패 판정은 서버가 담당한다.
 */
public class WordLinkClient {

    private final JFrame frame = new JFrame("WordLink - 끝말잇기");

    // 서버 메시지 전송 전용 스레드
    private final ExecutorService sender =
            Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "wordlink-send");
        t.setDaemon(true);
        return t;
    });

    private volatile ClientConnection connection;
    private volatile boolean closed;

    private String host = "127.0.0.1";
    private String name = "";

    // 현재 표시 중인 화면
    private enum Screen {
        LOGIN, LOBBY, ROOM, GAME, RESULT
    }

    private Screen screen = Screen.LOGIN;

    // 게임방 정보
    private int roomId;
    private int seconds = 15;

    private String roomTitle = "";
    private String owner = "";
    private String level = "NORMAL";

    // 게임 진행 정보
    private String turn = "";
    private String startChars = "";
    private String word = "";

    private boolean pending;
    private boolean leaving;
    private boolean sound;

    private long deadline;
    private int lastSeconds;

    // 서버에서 받은 참가자별 정보
    private final Map<String, Integer> ready =
            new LinkedHashMap<>();

    private final Map<String, Integer> counts =
            new LinkedHashMap<>();

    private final Map<String, Integer> scores =
            new LinkedHashMap<>();

    private final DefaultListModel<Room> rooms =
            new DefaultListModel<>();

    private final DefaultListModel<String> players =
            new DefaultListModel<>();

    private ChatPanel chat;
 // 이전 참가자 목록을 기억해 입장과 퇴장을 구분한다.
    private final Set<String> previousPlayers =
            new LinkedHashSet<>();

    private boolean playerListInitialized;

    // 점수 획득 효과를 표시하는 라벨
    private JLabel scoreEffect;
    private JLabel status;
    private JLabel turnLabel;
    private JLabel wordLabel;
    private JLabel timeLabel;
    private JLabel countLabel;
    private JLabel roomLabel;

    private JButton readyButton;
    private JButton kickButton;
    private JButton levelButton;
    private JButton submit;

    private JList<String> playerList;
    private JTextField wordField;
    private JTextArea history;
    private JPanel ranks;
    private JProgressBar bar;

    private final javax.swing.Timer timer =
            new javax.swing.Timer(100, e -> tick());

    // 서버에서 전달받은 게임방 정보
    private record Room(
            int id,
            String level,
            String state,
            int size,
            String title
    ) {
        public String toString() {
            return "#" + id + "  " + title
                    + "   |   " + level
                    + "   |   " + size + "명   |   "
                    + (state.equals("PLAY")
                    ? "게임 중" : "입장 가능");
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(
                () -> new WordLinkClient().open()
        );
    }

    private void open() {
        frame.setDefaultCloseOperation(
                JFrame.DO_NOTHING_ON_CLOSE
        );

        frame.addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                quit();
            }
        });

        login("");
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    // ==================== 공통 UI ====================

    private JLabel label(String text, int size) {
        JLabel l = WordLinkUI.label(
                text, size, Font.BOLD, WordLinkUI.INK
        );

        l.putClientProperty("html.disable", true);
        return l;
    }

    private JPanel row() {
        return WordLinkUI.transparent(
                new FlowLayout(FlowLayout.RIGHT, 8, 0)
        );
    }

    private JButton button(
            String text,
            boolean primary,
            Runnable action
    ) {
        JButton b = WordLinkUI.button(text, primary);
        b.addActionListener(e -> action.run());
        return b;
    }

    private JPanel page(Screen next, String title) {
        screen = next;

        JPanel p = WordLinkUI.page(
                new BorderLayout(0, 12)
        );

        p.add(
                WordLinkUI.header(title, name + " 님"),
                BorderLayout.NORTH
        );

        return p;
    }

    private void show(JPanel p, int w, int h) {
        frame.setContentPane(p);
        frame.setMinimumSize(new Dimension(w, h));
        frame.setSize(w, h);
        frame.revalidate();
        frame.repaint();
    }

    private void footer(
            JPanel p,
            JPanel buttons,
            String text
    ) {

        buttons.add(
                button("게임 규칙", false, this::showRules),
                0
        );

        JPanel f = WordLinkUI.transparent(
                new BorderLayout(8, 0)
        );

        status = label(text, 13);
        status.setForeground(WordLinkUI.ACCENT);

        f.add(status, BorderLayout.CENTER);
        f.add(buttons, BorderLayout.EAST);

        p.add(f, BorderLayout.SOUTH);
    }

    private void notice(String text) {
        if (status != null) {
            status.setText(text);
        }
    }

    private JScrollPane scroll(Component c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(BorderFactory.createEmptyBorder());
        return s;
    }

    private <T> JList<T> list(
            DefaultListModel<T> model
    ) {
        JList<T> l = new JList<>(model);

        l.setFont(new Font(
                WordLinkUI.FONT, Font.PLAIN, 15
        ));

        l.setFixedCellHeight(38);

        l.setSelectionMode(
                ListSelectionModel.SINGLE_SELECTION
        );

        l.setSelectionBackground(WordLinkUI.PALE);
        l.setSelectionForeground(WordLinkUI.INK);

        l.setCellRenderer(new DefaultListCellRenderer() {
            public Component getListCellRendererComponent(
                    JList<?> a,
                    Object v,
                    int i,
                    boolean sel,
                    boolean focus
            ) {
                JLabel x = (JLabel)
                        super.getListCellRendererComponent(
                                a, v, i, sel, focus
                        );

                x.putClientProperty("html.disable", true);
                x.setText(String.valueOf(v));

                return x;
            }
        });

        return l;
    }

    // ==================== 로그인 ====================

    private void login(String error) {
        screen = Screen.LOGIN;

        JPanel p = WordLinkUI.page(
                new BorderLayout(0, 12)
        );

        p.add(
                new WordLinkUI.BrandArt(),
                BorderLayout.CENTER
        );

        JPanel card = WordLinkUI.paper(
                new GridBagLayout(), 18
        );

        GridBagConstraints g = WordLinkUI.baseGrid();

        JTextField ip = WordLinkUI.field();
        JTextField nick = WordLinkUI.field();

        ip.setText(host);
        nick.setText(name);

        ip.setPreferredSize(new Dimension(280, 40));
        nick.setPreferredSize(new Dimension(280, 40));

        JLabel info = label(
                error.isEmpty() ? "닉네임 2~10자" : error,
                12
        );

        JButton join = WordLinkUI.button(
                "게임 입장", true
        );

        join.addActionListener(e -> {
            String n = nick.getText().trim();
            String h = ip.getText().trim();

            if (n.length() < 2
                    || n.length() > 10
                    || n.matches(".*[\\s,:<>].*")
                    || n.chars().anyMatch(
                            Character::isWhitespace
                    )) {

                info.setText(
                        "공백·쉼표·콜론 없이 2~10자"
                );
                return;
            }

            if (h.isEmpty()) {
                info.setText("서버 IP를 입력하세요.");
                return;
            }

            name = n;
            host = h;

            join.setEnabled(false);
            info.setText("접속 중...");

            connect();
        });

        nick.addActionListener(e -> join.doClick());

        WordLinkUI.addGridRow(
                card, g, 0,
                label("서버 IP · 포트 30000", 14)
        );

        WordLinkUI.addGridRow(card, g, 1, ip);

        WordLinkUI.addGridRow(
                card, g, 2, label("닉네임", 14)
        );

        WordLinkUI.addGridRow(card, g, 3, nick);
        WordLinkUI.addGridRow(card, g, 4, join);
        WordLinkUI.addGridRow(card, g, 5, info);

        p.add(card, BorderLayout.SOUTH);
        show(p, 460, 680);
    }

    // ==================== 서버 연결 ====================

    // 네트워크 작업을 GUI 스레드와 분리하여
    // 서버 응답을 기다리는 동안 화면이 멈추지 않도록 한다.
    private void connect() {
        ClientConnection c = new ClientConnection();

        connection = c;

        String h = host;
        String n = name;

        Thread reader = new Thread(() -> {

            String error = "서버 연결이 끊겼습니다.";

            try {
                c.connect(h, 30000);
                c.setReadTimeout(5000);
                c.send("/JOIN " + n);

                String reply = c.receive();

                if (!reply.startsWith("/JOIN_OK ")) {
                    error = explain(
                            reply.substring(
                                    reply.indexOf(' ') + 1
                            )
                    );
                    return;
                }

                c.setReadTimeout(0);

                SwingUtilities.invokeLater(() -> {
                    if (connection == c && !closed) {
                        enterLobby();
                    }
                });

                // 접속 후 서버 메시지를 계속 수신한다.
                while (!closed) {
                    String msg = c.receive();

                    SwingUtilities.invokeLater(() -> {
                        if (connection == c && !closed) {
                            receive(msg);
                        }
                    });
                }

            } catch (IOException ex) {
                error = "연결 오류: " + ex.getMessage();

            } finally {
                close(c);

                String text = error;

                SwingUtilities.invokeLater(() -> {
                    if (connection == c && !closed) {
                        connection = null;
                        timer.stop();
                        login(text);
                    }
                });
            }

        }, "wordlink-reader");

        reader.setDaemon(true);
        reader.start();
    }

    private void send(String command) {
        ClientConnection c = connection;

        if (c == null || closed) return;

        sender.execute(() -> {
            try {
                c.send(command);
            } catch (IOException ex) {
                close(c);
            }
        });
    }

    private void close(ClientConnection c) {
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    private void quit() {
        if (connection != null
                && screen != Screen.LOGIN
                && JOptionPane.showConfirmDialog(
                        frame,
                        "서버 접속을 종료할까요?",
                        "나가기",
                        JOptionPane.YES_NO_OPTION
                ) != JOptionPane.YES_OPTION) {
            return;
        }

        closed = true;
        timer.stop();

        ClientConnection c = connection;
        connection = null;

        if (c != null) {
            if (screen == Screen.LOGIN) {
                close(c);
            } else {
                sender.execute(() -> {
                    try {
                        c.send("/QUIT");
                    } catch (IOException ignored) {
                    } finally {
                        close(c);
                    }
                });
            }
        }

        sender.shutdown();
        frame.dispose();
    }

    // ==================== 로비 ====================


 // 새로운 방에 입장하면 채팅과 참가자 기록을 초기화한다.
 private void newChat() {

     previousPlayers.clear();
     playerListInitialized = false;

     chat = new ChatPanel(text -> {
         if (!leaving) {
             send("/CHAT " + text);
         }
     });
 }

 // 서버에서 받은 이전 참가자 목록과 현재 목록을 비교한다.
 private void updatePlayerNotice() {

     if (chat == null || roomId == 0) return;

     Set<String> current =
             new LinkedHashSet<>(ready.keySet());

     // 처음 방에 들어온 경우 자신의 입장만 표시한다.
     if (!playerListInitialized) {

         if (!current.contains(name)) return;

         chat.system(name + "님이 입장하셨습니다.");

         playerListInitialized = true;

     } else {

         // 새롭게 들어온 참가자
         for (String n : current) {

             if (!previousPlayers.contains(n)) {
                 chat.system(n + "님이 입장하셨습니다.");
             }
         }

         // 방에서 나간 참가자
         for (String n : previousPlayers) {

             if (!current.contains(n)) {
                 chat.system(n + "님이 퇴장하셨습니다.");
             }
         }
     }

     previousPlayers.clear();
     previousPlayers.addAll(current);
 }

 // 게임 방법 및 점수 규칙 안내
 private void showRules() {

     String rules =
             "1. 두 글자 이상의 한글 명사를 입력합니다.\n"
             + "2. 앞 단어의 마지막 글자로 시작합니다. 두음법칙도 적용됩니다.\n"
             + "3. 이미 사용한 단어는 다시 사용할 수 없습니다.\n\n"

             + "EASY 20초 / NORMAL 15초 / HARD 10초\n"
             + "인정된 단어 한 글자당 +10점, 시간 초과 시 -30점\n"
             + "시간 초과 시 게임이 끝나며 최고 점수가 승리합니다.\n"
             + "동점이면 인정 단어 수, 그것도 같으면 공동 승리입니다.\n\n"

             + "방장은 다른 참가자가 모두 준비하면 시작할 수 있습니다.\n"
             + "게임 중에는 도움말을 열어도 시간이 계속 흐릅니다.";

     JOptionPane pane = new JOptionPane(
             rules,
             JOptionPane.INFORMATION_MESSAGE
     );

     JDialog dialog = pane.createDialog(
             frame, "WordLink 게임 규칙"
     );

     dialog.setModal(false);

     dialog.setDefaultCloseOperation(
             WindowConstants.DISPOSE_ON_CLOSE
     );

     dialog.setVisible(true);
 }

 // 서버의 기존 점수와 새로운 점수를 비교하여 획득 점수를 표시한다.
 private void updateScores(String data) {

     Map<String, Integer> next = values(data);

     StringJoiner changes = new StringJoiner("   /   ");

     boolean negative = false;

     if (screen == Screen.GAME) {

         for (Map.Entry<String, Integer> entry
                 : next.entrySet()) {

             String n = entry.getKey();

             int delta = entry.getValue()
                     - scores.getOrDefault(n, 0);

             if (delta == 0) continue;

             changes.add(
                     n + " "
                     + (delta > 0 ? "+" : "")
                     + delta + "점"
             );

             if (delta < 0) {
                 negative = true;
             }
         }
     }

     // 실제 점수는 서버에서 받은 값을 그대로 사용한다.
     scores.clear();
     scores.putAll(next);

     refreshRanks();

     if (changes.length() > 0
             && scoreEffect != null
             && screen == Screen.GAME) {

         JLabel effect = scoreEffect;

         effect.setForeground(
                 negative
                         ? WordLinkUI.WARNING
                         : WordLinkUI.ACCENT
         );

         effect.setText(changes.toString());

         // 이전 효과가 남아 있으면 타이머를 종료한다.
         Object old = effect.getClientProperty("clearTimer");

         if (old instanceof javax.swing.Timer t) {
             t.stop();
         }

         // 1.8초 뒤 점수 획득 문구를 지운다.
         javax.swing.Timer clear =
                 new javax.swing.Timer(
                         1800,
                         e -> effect.setText(" ")
                 );

         clear.setRepeats(false);

         effect.putClientProperty("clearTimer", clear);

         clear.start();
     }
 }

    private void enterLobby() {
        timer.stop();

        roomId = 0;
        owner = "";

        ready.clear();
        counts.clear();
        scores.clear();

        pending = false;
        leaving = false;

        rooms.clear();

        newChat();
        showLobby();
    }

    private void showLobby() {
        JPanel p = page(
                Screen.LOBBY, "게임방 목록"
        );

        JPanel card = WordLinkUI.paper(
                new BorderLayout(0, 10), 16
        );

        card.add(
                label("입장할 게임방을 선택하세요", 18),
                BorderLayout.NORTH
        );

        JList<Room> list = list(rooms);

        card.add(
                scroll(list), BorderLayout.CENTER
        );

        JPanel actions = row();

        actions.add(button(
                "방 만들기", true, this::createRoom
        ));

        actions.add(button("입장", true, () -> {
            Room r = list.getSelectedValue();

            if (r == null) {
                notice("게임방을 선택하세요.");

            } else if (r.state().equals("PLAY")) {
                notice(
                        "게임 중인 방에는 입장할 수 없습니다."
                );

            } else if (!pending) {
                pending = true;
                send("/ROOM_JOIN " + r.id());
            }
        }));

        card.add(actions, BorderLayout.SOUTH);

        JPanel body = WordLinkUI.transparent(
                new GridLayout(1, 2, 12, 0)
        );

        body.add(card);
        body.add(chat);

        p.add(body);

        JPanel f = row();

        f.add(button(
                "접속 종료", false, this::quit
        ));

        footer(
                p, f, "방 목록은 자동으로 갱신됩니다."
        );

        show(p, 900, 600);
    }

    private JComboBox<String> levels(String selected) {
        JComboBox<String> box = new JComboBox<>(
                new String[]{"EASY", "NORMAL", "HARD"}
        );

        box.setSelectedItem(selected);

        return box;
    }

    // 방 이름과 난이도를 선택해 서버에 방 생성을 요청한다.
    private void createRoom() {
        if (pending) return;

        JTextField title = WordLinkUI.field();
        title.setText(name + "의 방");

        JComboBox<String> choice = levels("NORMAL");

        JPanel p = new JPanel(
                new GridLayout(0, 1, 0, 6)
        );

        p.add(new JLabel("방 이름 (1~20자)"));
        p.add(title);

        p.add(new JLabel(
                "난이도: EASY 20초 / NORMAL 15초 / HARD 10초"
        ));

        p.add(choice);

        if (JOptionPane.showConfirmDialog(
                frame,
                p,
                "게임방 만들기",
                JOptionPane.OK_CANCEL_OPTION
        ) != JOptionPane.OK_OPTION) {
            return;
        }

        String t = title.getText().trim();

        if (t.isEmpty()
                || t.length() > 20
                || t.contains(":")
                || t.contains(",")) {

            notice("방 이름 형식을 확인하세요.");
            return;
        }

        pending = true;

        send("/ROOM_CREATE "
                + choice.getSelectedItem()
                + " " + t);
    }

    // ==================== 게임방 대기실 ====================

    private boolean isHost() {
        return name.equals(owner);
    }

    private void showRoom() {
        JPanel p = page(Screen.ROOM, "대기실");

        JPanel card = WordLinkUI.paper(
                new BorderLayout(0, 10), 16
        );

        roomLabel = label("", 18);
        card.add(roomLabel, BorderLayout.NORTH);

        playerList = list(players);

        card.add(
                scroll(playerList),
                BorderLayout.CENTER
        );

        JPanel actions = row();

        // 방장만 난이도를 변경할 수 있다.
        levelButton = button(
                "난이도 변경", false, () -> {

            JComboBox<String> c = levels(level);

            if (JOptionPane.showConfirmDialog(
                    frame,
                    c,
                    "난이도 변경",
                    JOptionPane.OK_CANCEL_OPTION
            ) == JOptionPane.OK_OPTION) {

                send("/LEVEL " + c.getSelectedItem());
            }
        });

        // 선택한 참가자를 강퇴한다.
        kickButton = button("강퇴", false, () -> {

            int i = playerList.getSelectedIndex();

            ArrayList<String> names =
                    new ArrayList<>(ready.keySet());

            if (i < 0 || i >= names.size()) {
                notice("참가자를 선택하세요.");
                return;
            }

            String n = names.get(i);

            if (n.equals(name)) return;

            if (JOptionPane.showConfirmDialog(
                    frame,
                    n + "님을 강퇴할까요?",
                    "강퇴",
                    JOptionPane.YES_NO_OPTION
            ) == JOptionPane.YES_OPTION) {

                send("/KICK " + n);
            }
        });

        // 방장은 시작, 일반 참가자는 준비 명령 전송
        readyButton = button(
                "준비하기", true, () -> {

            if (pending || leaving) return;

            pending = true;
            refreshRoom();

            send(isHost() ? "/START" : "/READY");
        });

        actions.add(levelButton);
        actions.add(kickButton);
        actions.add(readyButton);

        card.add(actions, BorderLayout.SOUTH);

        JPanel body = WordLinkUI.transparent(
                new GridLayout(1, 2, 12, 0)
        );

        body.add(card);
        body.add(chat);

        p.add(body);

        JPanel f = row();

        f.add(button(
                "방 나가기", false, this::leave
        ));

        footer(p, f, "");

        show(p, 900, 620);
        refreshRoom();
    }

    // 참가자 목록, 방장 권한, 준비 상태를 갱신한다.
    private void refreshRoom() {
        if (screen != Screen.ROOM) return;

        roomLabel.setText(
                "#" + roomId + "  " + roomTitle
                        + "  /  " + level
                        + " " + seconds + "초"
        );

        players.clear();

        ready.forEach((n, v) ->
                players.addElement(
                        n
                        + (n.equals(name) ? " (나)" : "")
                        + (n.equals(owner)
                            ? " · 방장"
                            : v == 1
                            ? " · 준비 완료"
                            : " · 대기 중")
                )
        );

        boolean all = ready.size() >= 2
                && ready.values().stream()
                .allMatch(v -> v == 1);

        readyButton.setText(
                isHost()
                        ? "게임 시작"
                        : ready.getOrDefault(name, 0) == 1
                        ? "준비 취소"
                        : "준비하기"
        );

        readyButton.setEnabled(
                !pending
                        && !leaving
                        && ready.containsKey(name)
                        && (!isHost() || all)
        );

        levelButton.setVisible(isHost());
        kickButton.setVisible(isHost());

        levelButton.setEnabled(!leaving);
        kickButton.setEnabled(!leaving);

        notice(
                ready.size() < 2
                        ? "최소 2명이 필요합니다."
                        : isHost()
                        ? "모두 준비하면 시작할 수 있습니다."
                        : "준비 후 방장의 시작을 기다려 주세요."
        );
    }

    // 방을 나가더라도 서버 연결은 유지한다.
    private void leave() {
        if (leaving) return;

        if (screen == Screen.GAME
                && JOptionPane.showConfirmDialog(
                        frame,
                        "게임 중에 나가시겠습니까?",
                        "기권",
                        JOptionPane.YES_NO_OPTION
                ) != JOptionPane.YES_OPTION) {

            return;
        }

        leaving = true;

        send("/ROOM_LEAVE");

        notice("로비로 이동 중...");

        if (screen == Screen.GAME) {
            updateInput();
        } else {
            refreshRoom();
        }
    }

    // ==================== 게임 화면 ====================

    private void showGame() {

        JPanel p = page(
                Screen.GAME, "끝말잇기 · " + level
        );

        // 왼쪽 실시간 순위
        JPanel rankCard = WordLinkUI.paper(
                new BorderLayout(0, 8), 13
        );

        rankCard.setPreferredSize(
                new Dimension(220, 200)
        );

        rankCard.add(
                label("실시간 순위", 17),
                BorderLayout.NORTH
        );

        ranks = WordLinkUI.transparent(
                new GridLayout(0, 1, 0, 6)
        );

        JPanel stack = WordLinkUI.transparent(
                new BorderLayout()
        );

        stack.add(ranks, BorderLayout.NORTH);
        rankCard.add(scroll(stack));

        // 가운데 게임 진행 영역
        JPanel board = WordLinkUI.paper(
                new BorderLayout(0, 10), 16
        );

        JPanel top = WordLinkUI.transparent(
                new GridLayout(0, 1, 0, 6)
        );

        turnLabel = label("차례 대기 중", 19);

        timeLabel = label(
                "남은 시간: " + seconds + "초", 19
        );

        countLabel = label("이어진 횟수: 0회", 15);

        bar = new JProgressBar(0, seconds);
        bar.setValue(seconds);
        bar.setForeground(WordLinkUI.SKY);

        top.add(turnLabel);
        top.add(timeLabel);
        top.add(bar);
        top.add(countLabel);

        board.add(top, BorderLayout.NORTH);

        wordLabel = WordLinkUI.centerLabel(
                "첫 단어",
                46,
                Font.BOLD,
                WordLinkUI.INK
        );

        // 현재 단어 아래에 획득 점수를 표시한다.
        scoreEffect = WordLinkUI.centerLabel(
                " ",
                19,
                Font.BOLD,
                WordLinkUI.ACCENT
        );

        scoreEffect.putClientProperty("html.disable", true);

        JPanel wordArea = WordLinkUI.transparent(
                new BorderLayout()
        );

        wordArea.add(wordLabel, BorderLayout.CENTER);

        wordArea.add(scoreEffect, BorderLayout.SOUTH);

        board.add(wordArea, BorderLayout.CENTER);

        JPanel input = WordLinkUI.transparent(
                new BorderLayout(8, 0)
        );

        wordField = WordLinkUI.field();

        submit = button(
                "제출", true, this::submitWord
        );

        wordField.addActionListener(e -> {
            if (submit.isEnabled()) {
                submitWord();
            }
        });

        input.add(wordField);
        input.add(submit, BorderLayout.EAST);

        board.add(input, BorderLayout.SOUTH);

        // 아래쪽 단어 기록
        JPanel log = WordLinkUI.paper(
                new BorderLayout(0, 8), 12
        );

        log.add(
                label("단어 기록", 16),
                BorderLayout.NORTH
        );

        history = new JTextArea();
        history.setEditable(false);

        history.setFont(new Font(
                WordLinkUI.FONT, Font.PLAIN, 15
        ));

        history.setBackground(WordLinkUI.PALE);

        log.add(scroll(history));

        JPanel bottom = WordLinkUI.transparent(
                new GridLayout(1, 2, 10, 0)
        );

        bottom.setPreferredSize(
                new Dimension(800, 205)
        );

        bottom.add(log);
        bottom.add(chat);

        JPanel body = WordLinkUI.transparent(
                new BorderLayout(10, 10)
        );

        body.add(rankCard, BorderLayout.WEST);
        body.add(board);
        body.add(bottom, BorderLayout.SOUTH);

        p.add(body);

        // 효과음 및 기권 버튼
        JPanel f = row();

        JButton audio = WordLinkUI.button(
                sound ? "소리 켜짐" : "소리 꺼짐",
                false
        );

        audio.addActionListener(e -> {
            sound = !sound;

            audio.setText(
                    sound ? "소리 켜짐" : "소리 꺼짐"
            );

            beep();
        });

        f.add(audio);

        f.add(button(
                "기권 / 방 나가기", false, this::leave
        ));

        footer(p, f, "게임 시작!");

        show(p, 900, 720);

        refreshRanks();
        updateInput();
    }

    // 서버에서 받은 점수를 기준으로 실시간 순위를 표시한다.
    private void refreshRanks() {
        if (screen != Screen.GAME) return;

        ranks.removeAll();

        int pos = 0;
        int rank = 0;

        String prev = null;

        for (String n :
                GameResultPanel.sorted(scores, counts)) {

            if (!ready.containsKey(n)) continue;

            pos++;

            if (prev == null
                    || !Objects.equals(
                            scores.get(prev), scores.get(n)
                    )
                    || !Objects.equals(
                            counts.get(prev), counts.get(n)
                    )) {
                rank = pos;
            }

            prev = n;

            JPanel r = new WordLinkUI.RoundPanel(
                    new BorderLayout(4, 0),
                    n.equals(turn)
                            ? WordLinkUI.LIME
                            : WordLinkUI.PALE,
                    null,
                    14
            );

            r.setBorder(
                    BorderFactory.createEmptyBorder(
                            8, 8, 8, 8
                    )
            );

            r.add(label(
                    rank + "위  "
                            + n
                            + (n.equals(name) ? " (나)" : "")
                            + " · "
                            + counts.getOrDefault(n, 0)
                            + "개",
                    13
            ));

            r.add(
                    label(
                            scores.getOrDefault(n, 0)
                                    + "점",
                            14
                    ),
                    BorderLayout.EAST
            );

            ranks.add(r);
        }

        ranks.revalidate();
        ranks.repaint();
    }

    // ==================== 단어 제출 ====================

    private void submitWord() {
        if (!submit.isEnabled()) return;

        String w = wordField.getText().trim();

        if (w.isEmpty()) return;

        if (w.length() < 2
                || !w.matches("[가-힣]+")) {

            notice("한글 두 글자 이상을 입력하세요.");
            return;
        }

        pending = true;

        updateInput();

        notice("단어 확인 중...");

        send("/WORD " + w);
    }

    // 자신의 차례이고 시간이 남아 있을 때만 입력 가능
    private void updateInput() {
        if (screen != Screen.GAME) return;

        boolean enabled = name.equals(turn)
                && !pending
                && !leaving
                && deadline > System.nanoTime();

        wordField.setEnabled(enabled);
        submit.setEnabled(enabled);
    }

    // ==================== 타이머 ====================

    // 타이머는 화면 표시용이다.
    // 실제 시간 초과 판정은 서버에서 처리한다.
    private void tick() {
        if (screen != Screen.GAME) {
            timer.stop();
            return;
        }

        int left = (int) Math.max(
                0,
                Math.ceil(
                        (deadline - System.nanoTime())
                                / 1_000_000_000.0
                )
        );

        timeLabel.setText("남은 시간: " + left + "초");
        bar.setValue(left);

        Color color = left <= 5
                ? WordLinkUI.WARNING
                : WordLinkUI.ACCENT;

        timeLabel.setForeground(color);
        bar.setForeground(color);

        if (left <= 5
                && left != lastSeconds
                && name.equals(turn)) {
            beep();
        }

        lastSeconds = left;

        if (left == 0) {
            timer.stop();
            updateInput();

            notice(pending
                    ? "단어 확인 중..."
                    : "서버 결과를 기다리는 중...");
        }
    }

    private void beep() {
        if (sound) {
            Toolkit.getDefaultToolkit().beep();
        }
    }

    // ==================== 서버 메시지 처리 ====================

    private void receive(String msg) {

        String[] a = msg.split(" ", 2);

        String data = a.length == 2
                ? a[1].trim()
                : "";

        try {
            switch (a[0]) {

                // 게임방 목록 수신
                case "/ROOM_LIST" -> {

                    if (screen != Screen.LOBBY) {
                        enterLobby();
                    }

                    rooms.clear();

                    if (!data.isEmpty()) {

                        for (String item : data.split(",")) {

                            String[] r = item.split(":", 5);

                            if (r.length == 5) {

                                rooms.addElement(new Room(
                                        Integer.parseInt(r[0]),
                                        r[1],
                                        r[2],
                                        Integer.parseInt(r[3]),
                                        r[4]
                                ));
                            }
                        }
                    }
                }

                // 방 입장 승인 또는 방 정보 변경

case "/ROOM_INFO" -> {

    String[] r = data.split(" ", 5);

    if (r.length != 5) return;

    int id = Integer.parseInt(r[0]);

    boolean fresh = id != roomId
            || screen == Screen.LOBBY;

    // 변경되기 전 방장과 난이도 저장
    String oldOwner = owner;
    String oldLevel = level;

    if (!owner.equals(r[1])) {
        pending = false;
    }

    roomId = id;
    owner = r[1];
    level = r[2];
    seconds = Integer.parseInt(r[3]);
    roomTitle = r[4];

    if (fresh) {

        ready.clear();

        pending = false;
        leaving = false;

        newChat();
        showRoom();

    } else {

        // 방장이 변경되었을 때
        if (!oldOwner.isEmpty()
                && !oldOwner.equals(owner)) {

            chat.system(
                    owner + "님이 새로운 방장이 되었습니다."
            );
        }

        // 난이도가 변경되었을 때
        if (!oldLevel.equals(level)) {

            chat.system(
                    "난이도가 " + level
                    + " (" + seconds
                    + "초)로 변경되었습니다."
            );
        }

        refreshRoom();
    }
}


             // 참가자 목록 및 준비 상태 갱신
case "/PLAYER_LIST" -> {

    Integer before = ready.get(name);

    ready.clear();
    ready.putAll(values(data));

    // 참가자 목록의 변화가 있으면 채팅창에 알림 표시
    updatePlayerNotice();

    if (screen == Screen.ROOM) {

        if (!isHost()
                && !Objects.equals(
                        before, ready.get(name)
                )) {

            pending = false;
        }

        refreshRoom();

    } else if (screen == Screen.GAME) {

        refreshRanks();
    }
}

                // 방 관련 요청 실패
                case "/ROOM_FAIL" -> {
                    pending = false;
                    leaving = false;

                    refreshRoom();
                    updateInput();

                    notice(explain(data));
                }

                // 방장에게 강퇴된 경우
                case "/KICKED" -> {
                    enterLobby();

                    notice(
                            "방장에 의해 퇴장되었습니다."
                    );
                }

                // 방장이 시작하면 모든 참가자가 게임 화면으로 이동
                case "/GAME_START" -> {

                    if (leaving) return;

                    timer.stop();

                    counts.clear();
                    scores.clear();

                    for (String n : data.split(",")) {

                        counts.put(n, 0);
                        scores.put(n, 0);
                    }

                    turn = "";
                    startChars = "";
                    word = "";

                    deadline = 0;
                    pending = false;

                    chat.system("게임이 시작되었습니다!");

                    showGame();
                }

                // 서버가 알려 준 차례와 시작 글자
                case "/TURN" -> {

                    if (screen != Screen.GAME
                            || leaving) return;

                    String[] t = data.split(" ", 2);

                    turn = t[0];

                    startChars = t.length > 1
                            ? t[1]
                            : "";

                    pending = false;

                    deadline = System.nanoTime()
                            + seconds * 1_000_000_000L;

                    lastSeconds = seconds + 1;

                    turnLabel.setText(
                            name.equals(turn)
                                    ? "내 차례!"
                                    : turn + "님의 차례"
                    );

                    notice(name.equals(turn)
                            ? startChars.isEmpty()
                                ? "첫 단어를 입력하세요."
                                : "시작 글자: " + startChars
                            : "상대방의 차례입니다.");

                    updateInput();

                    if (submit.isEnabled()) {
                        wordField.requestFocusInWindow();
                    }

                    refreshRanks();
                    tick();
                    timer.start();
                }

                // 서버에서 인정한 단어와 개인별 단어 수
                case "/WORD_OK" -> {

                    if (screen != Screen.GAME) return;

                    String[] w = data.split(" ", 3);

                    if (w.length != 3) return;

                    word = w[1];

                    counts.put(
                            w[0], Integer.parseInt(w[2])
                    );

                    String safe = word
                            .replace("&", "&amp;")
                            .replace("<", "&lt;")
                            .replace(">", "&gt;");

                    // 마지막 글자를 파란색으로 강조
                    wordLabel.setText(
                            "<html>"
                            + safe.substring(
                                    0, safe.length() - 1
                            )
                            + "<font color='#186BB7'>"
                            + safe.substring(
                                    safe.length() - 1
                            )
                            + "</font></html>"
                    );

                    history.append(
                            w[0] + " : " + word + "\n"
                    );

                    history.setCaretPosition(
                            history.getDocument().getLength()
                    );

                    countLabel.setText(
                            "이어진 횟수: "
                            + Math.max(
                                    0, history.getLineCount() - 2
                            )
                            + "회"
                    );

                    if (name.equals(w[0])) {
                        wordField.setText("");
                        beep();
                    }

                    timer.stop();

                    deadline = 0;
                    pending = false;

                    updateInput();
                    refreshRanks();
                }

                // 단어가 인정되지 않은 경우
                case "/WORD_FAIL" -> {

                    if (screen == Screen.GAME) {
                        pending = false;

                        updateInput();
                        notice(explain(data));
                        beep();
                    }
                }

                // 점수는 직접 계산하지 않고 서버 값을 사용한다.
                case "/SCORE" -> updateScores(data);

                // 게임 종료 및 최종 결과 표시
                case "/GAME_OVER" -> {

                    if (screen != Screen.GAME || leaving) return;

                    String[] r = data.split(" ", 4);

                    if (r.length != 4) return;

                    chat.system("게임이 종료되었습니다.");

                    timer.stop();

                    pending = false;
                    screen = Screen.RESULT;

                    counts.clear();
                    counts.putAll(values(r[3]));

                    ready.clear();

                    beep();

                    show(
                            new GameResultPanel(
                                    name,
                                    r[0],
                                    r[1],
                                    r[2],
                                    counts,
                                    scores,
                                    history.getLineCount() - 1,
                                    this::showRoom,
                                    this::leave
                            ),
                            900, 650
                    );
                }

                // 채팅 메시지
                case "/CHAT" -> {

                    String[] c = data.split(" ", 2);

                    if (chat != null && c.length == 2) {
                        chat.append(c[0], c[1]);
                    }
                }

                default -> {
                }
            }

        } catch (NumberFormatException ex) {
            notice("서버 메시지 형식 오류");
        }
    }

    // 닉네임:숫자 형식의 데이터를 Map으로 변환한다.
    // 준비 상태, 점수, 단어 수에 공통으로 사용한다.
    private Map<String, Integer> values(String text) {

        Map<String, Integer> map =
                new LinkedHashMap<>();

        if (!text.isEmpty()) {

            for (String item : text.split(",")) {

                String[] v = item.split(":", 2);

                if (v.length == 2) {

                    map.put(
                            v[0],
                            Integer.parseInt(v[1])
                    );
                }
            }
        }

        return map;
    }

    // 서버의 오류 코드를 사용자에게 보여줄 안내 문구로 변환
    private String explain(String reason) {

        return switch (reason) {

            case "INVALID_NAME" ->
                    "닉네임 형식이 올바르지 않습니다.";

            case "DUPLICATE_NAME" ->
                    "이미 사용 중인 닉네임입니다.";

            case "GAME_IN_PROGRESS" ->
                    "게임이 진행 중입니다.";

            case "NO_ROOM" ->
                    "이미 사라진 방입니다.";

            case "ALREADY_IN_ROOM" ->
                    "이미 방에 입장했습니다.";

            case "NOT_IN_ROOM" ->
                    "입장한 방이 없습니다.";

            case "INVALID_TITLE" ->
                    "방 이름 형식을 확인하세요.";

            case "INVALID_LEVEL" ->
                    "잘못된 난이도입니다.";

            case "NOT_HOST" ->
                    "방장만 사용할 수 있습니다.";

            case "NOT_ENOUGH" ->
                    "최소 두 명이 필요합니다.";

            case "NOT_READY" ->
                    "아직 준비하지 않은 참가자가 있습니다.";

            case "NO_PLAYER" ->
                    "해당 참가자가 없습니다.";

            case "NOT_PLAYING" ->
                    "게임이 진행 중이 아닙니다.";

            case "NOT_YOUR_TURN" ->
                    "내 차례가 아닙니다.";

            case "TOO_SHORT" ->
                    "두 글자 이상 입력하세요.";

            case "WRONG_START" ->
                    "앞 단어와 이어지지 않습니다.";

            case "ALREADY_USED" ->
                    "이미 나온 단어입니다.";

            case "DICT_ERROR" ->
                    "사전 연결 오류입니다. 다시 시도하세요.";

            case "NOT_IN_DICT" ->
                    "사전에 없는 단어입니다.";

            default ->
                    "요청을 처리하지 못했습니다: " + reason;
        };
    }
}