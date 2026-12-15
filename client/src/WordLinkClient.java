import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;

/** WordLink 클라이언트: 화면 구성과 서버 메시지 처리. */
public class WordLinkClient {

    // 팀원 서버와 동일하게 30000 포트를 쓴다. 다른 컴퓨터로 접속 시 IP만 수정.
    private static final String HOST = "127.0.0.1";
    private static final int PORT = 30000;
    private static final int TURN_SECONDS = 15;

    private JFrame frame;
    private volatile ClientConnection connection;
    private volatile boolean closing = false;
    private String nickname = "";

    // 화면 상태: 서버의 알림을 토대로 갱신한다.
    private boolean gameScreenShown = false;
    private boolean myTurn = false;
    private boolean waitingForWordResult = false;
    private String currentTurnName = "";
    private String requiredStart = "";
    private String currentWord = "";
    private boolean resultScreenShown;
    private boolean readyPending;
    private boolean disconnected;
    private JButton readyButton;
    private final Map<String, Integer> playerCounts = new LinkedHashMap<>();
    private final Map<String, Integer> readyStates = new LinkedHashMap<>();

    // 서버가 승인한 첫 단어는 '0회', 그 다음부터 1회씩 이어진 것으로 계산.
    private final List<String> wordHistory = new ArrayList<>();

    // 서버가 보낸 참가자 목록과 차례 순서를 저장한다.
    private final Set<String> observedNames = new LinkedHashSet<>();
    private JLabel rosterTitle;
    private JPanel playerStrip;
    private JProgressBar timeBar;

    private JButton joinButton;
    private JLabel loginStatusLabel;
    private JLabel lobbyStatusLabel;
    private DefaultListModel<String> observedPlayerModel;

    private JLabel turnLabel;
    private JLabel wordLabel;
    private JLabel timeLabel;
    private JLabel countLabel;
    private JLabel gameStatusLabel;
    private JTextArea historyArea;
    private JTextField wordField;
    private JButton submitButton;
    private JButton surrenderButton;

    // javax.swing.Timer는 EDT에서 1초마다 동작한다. 서버 시계가 아니므로 참고용.
    private final Timer displayTimer = new Timer(1000, e -> tickTimer());
    private int displaySeconds = TURN_SECONDS;
    private long turnDeadline;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new WordLinkClient().showLogin());
    }

    /** 처음 실행할 때 닉네임을 입력받는다. */
    private void showLogin() {
        frame = new JFrame("WordLink - 끝말잇기");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                // UI 종료 중 readUTF가 무한 대기하지 않도록 소켓을 닫아 준다.
                if (connection != null) confirmQuit();
                else {
                    closing = true;
                    displayTimer.stop();
                    frame.dispose();
                }
            }
        });

        // 로고와 입력 카드를 분리하여 게임 시작 화면처럼 구성한다.
        JPanel panel = WordLinkUI.page(new BorderLayout(0, 15));
        JComponent hero = new WordLinkUI.BrandArt();
        hero.setPreferredSize(new Dimension(320, 250));
        panel.add(hero, BorderLayout.CENTER);
        JPanel card = WordLinkUI.paper(new GridBagLayout(), 20);
        GridBagConstraints g = WordLinkUI.baseGrid();
        g.insets = new Insets(5, 0, 5, 0);
        JTextField nicknameField = WordLinkUI.field();
        nicknameField.setPreferredSize(new Dimension(280, 42));
        joinButton = WordLinkUI.button("게임 입장  ›", true);
        loginStatusLabel = WordLinkUI.label("닉네임은 2~10자로 입력해 주세요.", 12, Font.PLAIN, WordLinkUI.MUTED);

        joinButton.addActionListener(e -> {
            String input = nicknameField.getText().trim();
            if (input.length() < 2 || input.length() > 10 || input.chars().anyMatch(Character::isWhitespace) || input.contains(",") || input.contains(":")) {
                loginStatusLabel.setText("공백, 쉼표, 콜론 없이 2~10자로 입력해 주세요.");
                return;
            }
            nickname = input;
            connectAndJoin();
        });
        nicknameField.addActionListener(e -> joinButton.doClick());
        WordLinkUI.addGridRow(card, g, 0, WordLinkUI.label("닉네임", 14, Font.BOLD, WordLinkUI.INK));
        WordLinkUI.addGridRow(card, g, 1, nicknameField);
        WordLinkUI.addGridRow(card, g, 2, Box.createVerticalStrut(3));
        WordLinkUI.addGridRow(card, g, 3, joinButton);
        WordLinkUI.addGridRow(card, g, 4, loginStatusLabel);
        panel.add(card, BorderLayout.SOUTH);

        changeScreen(panel);
        frame.setMinimumSize(new Dimension(380, 530));
        frame.setSize(410, 570);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    /**
     * 네트워크 작업은 별도 스레드에서 실행한다.
     * Socket.connect/readUTF는 대기할 수 있어 EDT에서 호출하면 GUI가 멈춘다.
     */
    private void connectAndJoin() {
        joinButton.setEnabled(false);
        loginStatusLabel.setText("접속 중…");
        Thread reader = new Thread(() -> {
            ClientConnection c = new ClientConnection();
            boolean joined = false;
            try {
                c.connect(HOST, PORT);
                c.send("/JOIN " + nickname);
                String response = c.receive();
                if (!response.startsWith("/JOIN_OK")) {
                    SwingUtilities.invokeLater(() -> {
                        joinButton.setEnabled(true);
                        loginStatusLabel.setText(explainReason(response));
                    });
                    return;
                }
                if (closing) return;
                joined = true;
                connection = c;
                SwingUtilities.invokeLater(() -> {
                    if (closing) return;
                    observedNames.add(nickname);
                    showLobby();
                });

                // 서버는 참가 이후에도 계속 /TURN, /WORD_OK를 보낸다.
                while (true) {
                    String message = c.receive();
                    SwingUtilities.invokeLater(() -> handleServerMessage(message));
                }
            } catch (IOException ex) {
                final boolean hadJoined = joined;
                if (!closing) SwingUtilities.invokeLater(() -> connectionError(hadJoined, ex.getMessage()));
            } finally {
                try { c.close(); } catch (IOException ignored) { }
                if (connection == c) connection = null;
            }
        }, "wordlink-server-reader");
        reader.setDaemon(true);
        reader.start();
    }

    // 대기실에서는 서버의 준비 상태를 표시한다. 모든 참가자가 준비하면 서버가 게임을 시작한다.
    private void showLobby() {
        gameScreenShown = false;
        resultScreenShown = false;
        playerStrip = null;
        JPanel root = WordLinkUI.page(new BorderLayout(0, 16));
        root.add(WordLinkUI.header("대기실", nickname + " 님"), BorderLayout.NORTH);

        // 서버에서 전달된 참가자 목록만 표시한다.
        observedPlayerModel = new DefaultListModel<>();
        JList<String> playerList = new JList<>(observedPlayerModel);
        playerList.setBackground(WordLinkUI.PAPER);
        playerList.setFocusable(false);
        playerList.setFixedCellHeight(42);
        playerList.setCellRenderer((list, value, index, selected, focus) -> {
            JPanel row = new JPanel(new BorderLayout(10, 0));
            row.setBackground(value.equals(nickname) ? WordLinkUI.PALE : WordLinkUI.PAPER);
            row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, WordLinkUI.LINE),
                BorderFactory.createEmptyBorder(0, 5, 0, 5)));
            row.add(new WordLinkUI.Avatar(index), BorderLayout.WEST);
            row.add(WordLinkUI.label(value + (value.equals(nickname) ? " (나)" : ""), 15, Font.BOLD, WordLinkUI.INK), BorderLayout.CENTER);
            boolean ready = readyStates.getOrDefault(value, 0) == 1;
            row.add(WordLinkUI.label(ready ? "준비 완료" : "대기 중", 12, Font.BOLD, ready ? WordLinkUI.ACCENT : WordLinkUI.MUTED), BorderLayout.EAST);
            return row;
        });
        JScrollPane namesPane = new JScrollPane(playerList);
        namesPane.setBorder(BorderFactory.createEmptyBorder());
        namesPane.setPreferredSize(new Dimension(230, 170));
        JPanel roster = WordLinkUI.paper(new BorderLayout(0, 10), 16);
        rosterTitle = WordLinkUI.label("참가자", 17, Font.BOLD, WordLinkUI.INK);
        roster.add(rosterTitle, BorderLayout.NORTH);
        roster.add(namesPane, BorderLayout.CENTER);
        refreshObservedPlayers();

        JPanel settings = WordLinkUI.paper(new GridBagLayout(), 16);
        GridBagConstraints g = WordLinkUI.baseGrid();
        g.insets = new Insets(5, 0, 5, 0);
        // 서버에 아직 모드 선택 명령이 없어 일반 모드만 실제 플레이할 수 있다.
        readyButton = WordLinkUI.button("준비하기", true);
        readyButton.addActionListener(e -> {
            if (readyPending || disconnected) return;
            readyPending = true;
            readyButton.setEnabled(false);
            sendAsync("/READY");
        });
        WordLinkUI.addGridRow(settings, g, 0, WordLinkUI.label("게임 설정", 17, Font.BOLD, WordLinkUI.INK));
        WordLinkUI.addGridRow(settings, g, 1, WordLinkUI.label("일반 · 두 글자 이상", 15, Font.BOLD, WordLinkUI.INK));
        WordLinkUI.addGridRow(settings, g, 2, WordLinkUI.label("한 차례 15초 · 2명 이상", 13, Font.PLAIN, WordLinkUI.MUTED));
        WordLinkUI.addGridRow(settings, g, 3, WordLinkUI.label("모두 준비하면 게임이 시작됩니다.", 13, Font.PLAIN, WordLinkUI.MUTED));
        WordLinkUI.addGridRow(settings, g, 4, readyButton);
        JPanel body = WordLinkUI.transparent(new GridLayout(2, 1, 0, 12));
        body.add(roster);
        body.add(settings);
        root.add(body, BorderLayout.CENTER);
        lobbyStatusLabel = WordLinkUI.label("입장 완료", 12, Font.PLAIN, WordLinkUI.ACCENT);
        JPanel footer = WordLinkUI.transparent(new BorderLayout(8, 0));
        footer.add(lobbyStatusLabel, BorderLayout.WEST);
        JButton leave = WordLinkUI.button("나가기", false);
        leave.addActionListener(e -> confirmQuit());
        footer.add(leave, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);
        changeScreen(root);
        frame.setMinimumSize(new Dimension(460, 650));
        frame.setSize(510, 680);
        refreshObservedPlayers();
        frame.setLocationRelativeTo(null);
    }

    private void refreshObservedPlayers() {
        if (observedPlayerModel != null) {
            observedPlayerModel.clear();
            for (String name : observedNames) observedPlayerModel.addElement(name);
        }
        if (rosterTitle != null) rosterTitle.setText("참가자 " + observedNames.size() + "명");
        if (readyButton != null && !gameScreenShown && !resultScreenShown) {
            boolean ready = readyStates.getOrDefault(nickname, 0) == 1;
            readyButton.setText(ready ? "준비 취소" : "준비하기");
            readyButton.setEnabled(!readyPending && !disconnected && readyStates.containsKey(nickname));
            if (lobbyStatusLabel != null) lobbyStatusLabel.setText(disconnected ? "연결이 끊겼습니다." : observedNames.size() < 2 ? "다른 참가자를 기다리는 중" : ready ? "다른 참가자를 기다리는 중" : "준비 버튼을 눌러 주세요.");
        }
        updatePlayerStrip();
    }

    // 게임 중에도 참가자와 현재 차례를 같은 순서로 표시한다.
    private void updatePlayerStrip() {
        if (playerStrip == null) return;
        playerStrip.removeAll();
        for (String name : observedNames) {
            boolean active = name.equals(currentTurnName);
            JPanel chip = new WordLinkUI.RoundPanel(new BorderLayout(0, 3), active ? new Color(240, 255, 162) : WordLinkUI.PALE, active ? WordLinkUI.LIME.darker() : WordLinkUI.LINE, 16);
            chip.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            chip.add(WordLinkUI.label(name + (name.equals(nickname) ? " (나)" : ""), 13, Font.BOLD, WordLinkUI.INK), BorderLayout.NORTH);
            chip.add(WordLinkUI.label(playerCounts.getOrDefault(name, 0) + "개 · " + (active ? "지금 차례" : "대기 중"), 11, Font.PLAIN, active ? WordLinkUI.ACCENT : WordLinkUI.MUTED), BorderLayout.SOUTH);
            playerStrip.add(chip);
        }
        playerStrip.revalidate();
        playerStrip.repaint();
    }

    // 단어와 차례는 서버 승인 결과를 표시한다.
    private void showGame() {
        if (gameScreenShown) return;
        gameScreenShown = true;
        resultScreenShown = false;
        displaySeconds = TURN_SECONDS;
        JPanel root = WordLinkUI.page(new BorderLayout(0, 12));
        root.add(WordLinkUI.header("끝말잇기", nickname + " 님"), BorderLayout.NORTH);
        playerStrip = new JPanel(new GridLayout(0, 1, 0, 8));
        playerStrip.setOpaque(false);

        updatePlayerStrip();

        // 참가자는 왼쪽, 현재 단어는 가운데, 단어 기록은 아래에 배치한다.
        JPanel board = WordLinkUI.paper(new BorderLayout(0, 12), 16);
        turnLabel = WordLinkUI.label("차례 대기 중", 19, Font.BOLD, WordLinkUI.ACCENT);
        timeLabel = WordLinkUI.label("남은 시간: " + TURN_SECONDS + "초", 20, Font.BOLD, WordLinkUI.ACCENT);
        countLabel = WordLinkUI.label("이어진 횟수: " + Math.max(0, wordHistory.size() - 1) + "회", 17, Font.BOLD, WordLinkUI.INK);
        JPanel metrics = WordLinkUI.transparent(new BorderLayout(0, 8));
        JPanel numbers = WordLinkUI.transparent(new BorderLayout());
        numbers.add(timeLabel, BorderLayout.WEST);
        numbers.add(countLabel, BorderLayout.EAST);
        timeBar = new JProgressBar(0, TURN_SECONDS);
        timeBar.setUI(new javax.swing.plaf.basic.BasicProgressBarUI());
        timeBar.setValue(displaySeconds);
        timeBar.setForeground(WordLinkUI.SKY);
        timeBar.setBackground(WordLinkUI.LINE);
        timeBar.setBorderPainted(false);
        timeBar.setPreferredSize(new Dimension(200, 10));
        metrics.add(turnLabel, BorderLayout.NORTH);
        metrics.add(numbers, BorderLayout.CENTER);
        metrics.add(timeBar, BorderLayout.SOUTH);
        board.add(metrics, BorderLayout.NORTH);
        JPanel wordTile = new WordLinkUI.RoundPanel(new GridBagLayout(), WordLinkUI.PALE, WordLinkUI.SKY, 30);
        GridBagConstraints g = WordLinkUI.baseGrid();
        g.insets = new Insets(4, 8, 4, 8);
        JLabel wordCaption = WordLinkUI.centerLabel("현재 단어", 15, Font.BOLD, WordLinkUI.ACCENT);
        wordLabel = WordLinkUI.centerLabel(currentWord.isEmpty() ? "첫 단어" : currentWord, 48, Font.BOLD, WordLinkUI.INK);
        WordLinkUI.addGridRow(wordTile, g, 0, wordCaption);
        WordLinkUI.addGridRow(wordTile, g, 1, wordLabel);
        board.add(wordTile, BorderLayout.CENTER);
        wordField = WordLinkUI.field();
        wordField.setPreferredSize(new Dimension(180, 38));
        submitButton = WordLinkUI.button("제출", true);
        submitButton.setEnabled(false);
        gameStatusLabel = WordLinkUI.label("차례 대기 중", 14, Font.PLAIN, WordLinkUI.MUTED);
        JPanel wordInputRow = WordLinkUI.transparent(new BorderLayout(8, 0));
        wordInputRow.add(wordField, BorderLayout.CENTER);
        wordInputRow.add(submitButton, BorderLayout.EAST);
        JPanel bottom = WordLinkUI.transparent(new BorderLayout(0, 8));
        bottom.add(gameStatusLabel, BorderLayout.NORTH);
        bottom.add(wordInputRow, BorderLayout.CENTER);
        board.add(bottom, BorderLayout.SOUTH);

        JPanel logCard = WordLinkUI.paper(new BorderLayout(0, 10), 14);
        logCard.setPreferredSize(new Dimension(225, 140));
        logCard.add(WordLinkUI.label("단어 기록", 16, Font.BOLD, WordLinkUI.INK), BorderLayout.NORTH);
        historyArea = new JTextArea();
        historyArea.setEditable(false);
        historyArea.setFont(new Font(WordLinkUI.FONT, Font.PLAIN, 16));
        historyArea.setForeground(WordLinkUI.INK);
        historyArea.setBackground(WordLinkUI.PALE);
        historyArea.setMargin(new Insets(7, 10, 7, 10));
        historyArea.setLineWrap(true);
        historyArea.setWrapStyleWord(true);
        for (String item : wordHistory) historyArea.append(item + "\n");
        JScrollPane logPane = new JScrollPane(historyArea);
        logPane.setBorder(BorderFactory.createEmptyBorder());
        logCard.add(logPane, BorderLayout.CENTER);
        JPanel body = WordLinkUI.transparent(new BorderLayout(12, 12));
        JPanel playersCard = WordLinkUI.paper(new BorderLayout(0, 10), 13);
        playersCard.setPreferredSize(new Dimension(165, 220));
        playersCard.add(WordLinkUI.label("참가자", 16, Font.BOLD, WordLinkUI.INK), BorderLayout.NORTH);
        JPanel playerStack = WordLinkUI.transparent(new BorderLayout());
        playerStack.add(playerStrip, BorderLayout.NORTH);
        JScrollPane playerScroll = new JScrollPane(playerStack);
        playerScroll.setBorder(BorderFactory.createEmptyBorder());
        playerScroll.getViewport().setOpaque(false);
        playerScroll.setOpaque(false);
        playersCard.add(playerScroll, BorderLayout.CENTER);
        body.add(playersCard, BorderLayout.WEST);
        body.add(board, BorderLayout.CENTER);
        body.add(logCard, BorderLayout.SOUTH);
        root.add(body, BorderLayout.CENTER);

        surrenderButton = WordLinkUI.button("나가기", false);
        surrenderButton.addActionListener(e -> confirmQuit());
        submitButton.addActionListener(e -> submitWord());
        wordField.addActionListener(e -> { if (submitButton.isEnabled()) submitButton.doClick(); });
        JPanel footer = WordLinkUI.transparent(new BorderLayout());
        footer.add(WordLinkUI.label("일반 모드 · 15초 제한", 11, Font.PLAIN, WordLinkUI.MUTED), BorderLayout.WEST);
        footer.add(surrenderButton, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);
        changeScreen(root);
        frame.setMinimumSize(new Dimension(650, 560));
        frame.setSize(760, 660);
        // 타이머는 뒤이어 도착하는 /TURN 메시지부터 시작한다.
        updateTurnDisplay();
    }

    /** 현재 서버가 승인한 단어만 기록하므로, 임시 입력을 카운트하지 않는다. */
    private void submitWord() {
        if (!gameScreenShown || !myTurn || waitingForWordResult || disconnected || displaySeconds == 0) return;
        String word = wordField.getText().trim();
        if (word.isEmpty()) {
            gameStatusLabel.setText("단어를 입력해 주세요.");
            return;
        }
        if (word.chars().anyMatch(Character::isWhitespace)) {
            gameStatusLabel.setText("공백 없이 단어를 입력해 주세요.");
            return;
        }
        waitingForWordResult = true;
        submitButton.setEnabled(false);
        gameStatusLabel.setText("확인 중…");
        sendAsync("/WORD " + word);
    }

    // /QUIT는 접속 종료 요청이다. 게임 종료 여부는 서버가 결정한다.
    private void confirmQuit() {
        Object[] options = {"나가기", "취소"};
        int result = JOptionPane.showOptionDialog(frame,
            "게임에서 나갈까요?", "나가기", JOptionPane.DEFAULT_OPTION,
            JOptionPane.QUESTION_MESSAGE, null, options, options[1]);
        if (result != 0) return;
        closing = true;
        displayTimer.stop();
        myTurn = false;
        if (submitButton != null) submitButton.setEnabled(false);
        if (surrenderButton != null) surrenderButton.setEnabled(false);
        if (gameStatusLabel != null) gameStatusLabel.setText("게임에서 나갑니다.");
        // 기존 /QUIT를 전송하고 소켓을 닫은 뒤 창을 종료한다.
        closeConnectionAsync();
    }

    /** Socket writeUTF도 I/O 작업이므로 메인 화면 스레드에서 실행하지 않는다. */
    private void sendAsync(String command) {
        new Thread(() -> {
            try {
                ClientConnection c = connection;
                if (c == null) throw new IOException("서버 연결이 없습니다.");
                c.send(command);
            } catch (IOException ex) {
                if (!closing) SwingUtilities.invokeLater(() -> connectionError(true, ex.getMessage()));
            }
        }, "wordlink-send").start();
    }

    private void closeConnectionAsync() {
        new Thread(() -> {
            ClientConnection c = connection;
            if (c != null) {
                try {
                    c.send("/QUIT");
                } catch (IOException ignored) { }
                try { c.close(); } catch (IOException ignored) { }
            }
            SwingUtilities.invokeLater(() -> frame.dispose());
        }, "wordlink-disconnect").start();
    }

    /** 서버 메시지는 수신 스레드에서 읽고 EDT에서 화면에 반영한다. */
    private void handleServerMessage(String msg) {
        if (closing || disconnected) return;
        String[] message = msg.trim().split(" ", 2);
        String data = message.length == 2 ? message[1].trim() : "";
        switch (message[0]) {
            case "/PLAYER_LIST":
                // 예: player1:1,player2:0 (1은 준비 완료).
                Map<String, Integer> next = parseNameValues(data);
                if (readyPending && next.containsKey(nickname)
                    && !next.get(nickname).equals(readyStates.get(nickname))) readyPending = false;
                readyStates.clear();
                readyStates.putAll(next);
                if (!gameScreenShown) {
                    observedNames.clear();
                    observedNames.addAll(next.keySet());
                    refreshObservedPlayers();
                }
                break;
            case "/GAME_START":
                if (data.isEmpty()) return;
                // 서버에서 확정한 순서로 참가자를 표시하고 새 게임 기록을 초기화한다.
                displayTimer.stop();
                observedNames.clear();
                playerCounts.clear();
                for (String name : data.split(",")) {
                    observedNames.add(name);
                    playerCounts.put(name, 0);
                }
                wordHistory.clear();
                currentWord = currentTurnName = requiredStart = "";
                myTurn = waitingForWordResult = readyPending = false;
                gameScreenShown = false;
                showGame();
                break;
            case "/TURN":
                if (!gameScreenShown || data.isEmpty()) return;
                String[] turn = data.split(" ", 2);
                currentTurnName = turn[0];
                requiredStart = turn.length == 2 ? turn[1] : "";
                myTurn = nickname.equals(currentTurnName);
                waitingForWordResult = false;
                resetVisualTimer();
                updateTurnDisplay();
                updatePlayerStrip();
                break;
            case "/WORD_OK":
                if (!gameScreenShown) return;
                // 예: /WORD_OK player1 사과 2. 마지막 숫자는 해당 참가자의 누적 성공 횟수.
                int first = data.indexOf(' '), last = data.lastIndexOf(' ');
                if (first <= 0 || last <= first) return;
                String name = data.substring(0, first);
                int count;
                try { count = Integer.parseInt(data.substring(last + 1)); }
                catch (NumberFormatException ex) { return; }
                if (count < 0) return;
                playerCounts.put(name, count);
                currentWord = data.substring(first + 1, last);
                String entry = name + " : " + currentWord;
                wordHistory.add(entry);
                wordLabel.setText(currentWord);
                historyArea.append(entry + "\n");
                historyArea.setCaretPosition(historyArea.getDocument().getLength());
                countLabel.setText("이어진 횟수: " + Math.max(0, wordHistory.size() - 1) + "회");
                if (nickname.equals(name)) wordField.setText("");
                myTurn = waitingForWordResult = false;
                submitButton.setEnabled(false);
                wordField.setEnabled(false);
                displayTimer.stop();
                updatePlayerStrip();
                break;
            case "/WORD_FAIL":
                if (!gameScreenShown) return;
                waitingForWordResult = false;
                submitButton.setEnabled(myTurn && displaySeconds > 0);
                gameStatusLabel.setText(explainReason(msg));
                break;
            case "/GAME_OVER":
                if (!gameScreenShown) return;
                String[] result = data.split(" ", 4);
                if (result.length != 4) return;
                showResult(result[0], result[1], result[2], parseNameValues(result[3]));
                break;
            case "/CHAT":
                if (gameScreenShown) historyArea.append("[채팅] " + data + "\n");
                break;
            default: break;
        }
    }

    // /PLAYER_LIST와 /GAME_OVER의 닉네임:숫자 형식을 같은 메서드로 해석한다.
    private Map<String, Integer> parseNameValues(String data) {
        Map<String, Integer> values = new LinkedHashMap<>();
        if (!data.isEmpty()) for (String item : data.split(",")) {
            int colon = item.lastIndexOf(':');
            if (colon <= 0) continue;
            try { values.put(item.substring(0, colon), Integer.parseInt(item.substring(colon + 1))); }
            catch (NumberFormatException ignored) { }
        }
        return values;
    }

    // 승패와 최종 개인 기록은 서버가 보낸 값으로 표시한다.
    private void showResult(String reason, String loser, String winners, Map<String, Integer> counts) {
        displayTimer.stop();
        gameScreenShown = false;
        resultScreenShown = true;
        myTurn = waitingForWordResult = readyPending = false;
        currentTurnName = "";
        playerStrip = null;
        playerCounts.clear();
        playerCounts.putAll(counts);
        readyStates.clear(); // 새 대기실 목록을 받을 때까지 준비 버튼을 비활성화한다.
        JPanel root = WordLinkUI.page(new BorderLayout(0, 14));
        root.add(WordLinkUI.header("게임 결과", nickname + " 님"), BorderLayout.NORTH);
        JPanel card = WordLinkUI.paper(new BorderLayout(0, 14), 20);
        JPanel summary = WordLinkUI.transparent(new GridLayout(0, 1, 0, 8));
        boolean won = java.util.Arrays.asList(winners.split(",")).contains(nickname);
        summary.add(WordLinkUI.centerLabel(won ? "승리!" : nickname.equals(loser) ? "패배" : "게임 종료", 36, Font.BOLD, won ? WordLinkUI.ACCENT : WordLinkUI.INK));
        summary.add(WordLinkUI.centerLabel(loser + (reason.equals("TIMEOUT") ? "님의 시간 초과" : "님의 퇴장"), 15, Font.PLAIN, WordLinkUI.MUTED));
        summary.add(WordLinkUI.centerLabel("총 " + Math.max(0, wordHistory.size() - 1) + "회 연결", 17, Font.BOLD, WordLinkUI.INK));
        card.add(summary, BorderLayout.NORTH);
        JPanel rows = WordLinkUI.transparent(new GridLayout(0, 1, 0, 8));
        for (Map.Entry<String, Integer> p : counts.entrySet()) {
            boolean winner = java.util.Arrays.asList(winners.split(",")).contains(p.getKey());
            JPanel row = new WordLinkUI.RoundPanel(new BorderLayout(8, 0), winner ? new Color(240,255,162) : WordLinkUI.PALE, WordLinkUI.LINE, 16);
            row.setBorder(BorderFactory.createEmptyBorder(10,12,10,12));
            row.add(WordLinkUI.label(p.getKey() + (winner ? " · 승리" : " · 패배"), 15, Font.BOLD, WordLinkUI.INK), BorderLayout.CENTER);
            row.add(WordLinkUI.label(p.getValue() + "개", 16, Font.BOLD, WordLinkUI.ACCENT), BorderLayout.EAST);
            rows.add(row);
        }
        JPanel stack = WordLinkUI.transparent(new BorderLayout());
        stack.add(rows, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(stack);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        card.add(scroll, BorderLayout.CENTER);
        JButton back = WordLinkUI.button("대기실로 돌아가기", true);
        back.addActionListener(e -> {
            if (disconnected) { frame.dispose(); return; }
            observedNames.clear();
            observedNames.addAll(readyStates.keySet());
            showLobby();
        });
        card.add(back, BorderLayout.SOUTH);
        root.add(card, BorderLayout.CENTER);
        changeScreen(root);
    }

    /** /TURN 수신 시 화면과 입력 가능 여부를 바꾼다. */
    private void updateTurnDisplay() {
        if (!gameScreenShown) return;
        turnLabel.setText(myTurn ? "내 차례" : currentTurnName.isEmpty() ? "차례 대기 중" : currentTurnName + "님의 차례");
        turnLabel.setForeground(myTurn ? WordLinkUI.ACCENT : WordLinkUI.MUTED);
        if (myTurn) {
            gameStatusLabel.setText(requiredStart.isEmpty() ? "첫 단어를 입력해 주세요."
                : "'" + requiredStart + "'로 시작하는 단어를 입력해 주세요.");
            wordField.requestFocusInWindow();
        } else {
            gameStatusLabel.setText("상대방의 차례입니다.");
        }
        submitButton.setEnabled(myTurn && !waitingForWordResult && !disconnected && displaySeconds > 0);
        wordField.setEnabled(myTurn && !disconnected && displaySeconds > 0);
        updateTimeLabel();
    }

    // 표시용 타이머: 0초가 되어도 서버 대신 패배를 판정하지 않는다.
    private void resetVisualTimer() {
        displaySeconds = TURN_SECONDS;
        turnDeadline = System.nanoTime() + TURN_SECONDS * 1_000_000_000L;
        updateTimeLabel();
        displayTimer.restart();
    }

    private void tickTimer() {
        displaySeconds = (int) Math.max(0, Math.min(TURN_SECONDS, (turnDeadline - System.nanoTime() + 999_999_999L) / 1_000_000_000L));
        updateTimeLabel();
        if (displaySeconds == 0) {
            displayTimer.stop();
            if (gameScreenShown && myTurn) {
                submitButton.setEnabled(false);
                wordField.setEnabled(false);
                gameStatusLabel.setText("시간 초과 · 결과를 기다리는 중");
            }
        }
    }

    // 5초 이하일 때만 색을 바꾸어 남은 시간을 쉽게 확인할 수 있게 한다.
    private void updateTimeLabel() {
        if (timeLabel == null) return;
        timeLabel.setText("남은 시간: " + displaySeconds + "초");
        timeLabel.setForeground(displaySeconds <= 5 ? WordLinkUI.WARNING : WordLinkUI.ACCENT);
        timeBar.setValue(displaySeconds);
        timeBar.setForeground(displaySeconds <= 5 ? WordLinkUI.WARNING : WordLinkUI.SKY);
    }

    private void connectionError(boolean wasJoined, String error) {
        if (closing) return;
        System.err.println("연결 오류: " + error);
        if (!wasJoined) {
            joinButton.setEnabled(true);
            loginStatusLabel.setText("접속하지 못했습니다. 다시 시도해 주세요.");
        } else {
            disconnected = true;
            readyPending = false;
            if (readyButton != null) readyButton.setEnabled(false);
            myTurn = false;
            displayTimer.stop();
            if (gameScreenShown) {
                submitButton.setEnabled(false);
                wordField.setEnabled(false);
                gameStatusLabel.setText("연결이 끊겼습니다.");
            } else if (lobbyStatusLabel != null) {
                lobbyStatusLabel.setText("연결이 끊겼습니다.");
            }
        }
    }

    private String explainReason(String message) {
        String reason = message.replaceFirst("^/JOIN_FAIL\\s*", "")
            .replaceFirst("^/WORD_FAIL\\s*", "").trim();
        switch (reason) {
            case "INVALID_NAME": return "닉네임은 공백, 쉼표, 콜론 없이 2~10자로 입력해 주세요.";
            case "DUPLICATE_NAME": return "이미 등록된 닉네임입니다.";
            case "GAME_IN_PROGRESS": return "게임이 진행 중입니다. 잠시 후 다시 입장해 주세요.";
            case "NOT_PLAYING": return "게임이 시작되지 않았습니다.";
            case "DICT_ERROR": return "사전 연결에 문제가 있습니다.";
            case "NOT_YOUR_TURN": return "내 차례가 아닙니다.";
            case "TOO_SHORT": return "두 글자 이상 입력해 주세요.";
            case "WRONG_START": return "앞 단어와 이어지지 않습니다.";
            case "NOT_IN_DICT": return "우리말샘에 없는 단어입니다.";
            case "ALREADY_USED": return "이미 사용한 단어입니다.";
            case "GAME_ENDED": return "이미 종료된 게임입니다.";
            case "ROOM_FULL": return "참가 인원이 가득 찼습니다.";
            default: return "요청을 처리하지 못했습니다.";
        }
    }

    private void changeScreen(JPanel panel) {
        frame.setContentPane(panel);
        frame.revalidate();
        frame.repaint();
    }
}
