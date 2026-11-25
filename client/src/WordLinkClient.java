import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** WordLink 클라이언트: 화면 구성과 서버 메시지 처리. */
public class WordLinkClient {

    // 팀원 서버와 동일하게 30000 포트를 쓴다. 다른 컴퓨터로 접속 시 IP만 수정.
    private static final String HOST = "127.0.0.1";
    private static final int PORT = 30000;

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
    private String gameOverMessage;

    // 서버가 승인한 첫 단어는 '0회', 그 다음부터 1회씩 이어진 것으로 계산.
    private final List<String> wordHistory = new ArrayList<>();

    // /PLAYERS를 받은 경우 전체 명단을 사용한다. 미지원 서버에서는 확인된 이름만 표시.
    private final Set<String> observedNames = new LinkedHashSet<>();
    private boolean hasFullRoster = false;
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
    private int displaySeconds = 30;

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
            if (input.length() < 2 || input.length() > 10 || input.matches(".*\\s+.*")) {
                loginStatusLabel.setText("공백 없이 2~10자로 입력해 주세요.");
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

    // 기존 서버는 접속 직후 턴을 보낸다. 연습 모드에서는 시작 버튼을 누를 때 화면과 타이머를 시작한다.
    private void showLobby() {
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
            row.add(WordLinkUI.label(value, 15, Font.BOLD, WordLinkUI.INK), BorderLayout.CENTER);
            row.add(WordLinkUI.label(value.equals(nickname) ? "나" : "접속", 12, Font.PLAIN, WordLinkUI.ACCENT), BorderLayout.EAST);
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
        // 서버 연동 전에는 선택 화면만 제공한다.
        JComboBox<String> lengthCombo = new JComboBox<>(new String[]{"일반 (2글자 이상)", "3글자 이상", "3글자 이하"});
        JComboBox<String> topicCombo = new JComboBox<>(new String[]{"전체 단어", "동물", "과일"});
        for (JComboBox<String> combo : java.util.Arrays.asList(lengthCombo, topicCombo)) {
            combo.setFont(new Font(WordLinkUI.FONT, Font.PLAIN, 14));
            combo.setPreferredSize(new Dimension(230, 35));
            combo.setBackground(WordLinkUI.PALE);
            combo.setForeground(WordLinkUI.INK);
        }
        JButton openGameButton = WordLinkUI.button("게임 시작하기", true);
        openGameButton.addActionListener(e -> showGame());
        WordLinkUI.addGridRow(settings, g, 0, WordLinkUI.label("게임 설정", 17, Font.BOLD, WordLinkUI.INK));
        WordLinkUI.addGridRow(settings, g, 1, Box.createVerticalStrut(4));
        WordLinkUI.addGridRow(settings, g, 2, WordLinkUI.label("글자 수 규칙", 12, Font.BOLD, WordLinkUI.INK));
        WordLinkUI.addGridRow(settings, g, 3, lengthCombo);
        WordLinkUI.addGridRow(settings, g, 4, WordLinkUI.label("주제", 12, Font.BOLD, WordLinkUI.INK));
        WordLinkUI.addGridRow(settings, g, 5, topicCombo);
        WordLinkUI.addGridRow(settings, g, 6, openGameButton);
        JPanel body = WordLinkUI.transparent(new GridLayout(2, 1, 0, 12));
        body.add(roster);
        body.add(settings);
        root.add(body, BorderLayout.CENTER);
        lobbyStatusLabel = WordLinkUI.label("입장 완료", 12, Font.PLAIN, WordLinkUI.ACCENT);
        JPanel footer = WordLinkUI.transparent(new BorderLayout(8, 0));
        footer.add(lobbyStatusLabel, BorderLayout.WEST);
        footer.add(WordLinkUI.label("연습 모드 · 규칙 미적용", 11, Font.PLAIN, WordLinkUI.MUTED), BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);
        changeScreen(root);
        frame.setMinimumSize(new Dimension(460, 650));
        frame.setSize(510, 680);
        frame.setLocationRelativeTo(null);
    }

    private void refreshObservedPlayers() {
        if (observedPlayerModel != null) {
            observedPlayerModel.clear();
            for (String name : observedNames) observedPlayerModel.addElement(name);
        }
        if (rosterTitle != null) rosterTitle.setText(hasFullRoster
            ? "참가자 " + observedNames.size() + "명" : "확인된 참가자");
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
            chip.add(WordLinkUI.label(active ? "지금 차례" : "대기 중", 11, Font.PLAIN, active ? WordLinkUI.ACCENT : WordLinkUI.MUTED), BorderLayout.SOUTH);
            playerStrip.add(chip);
        }
        playerStrip.revalidate();
        playerStrip.repaint();
    }

    // 단어와 차례는 서버 승인 결과를 표시한다.
    private void showGame() {
        if (gameScreenShown) return;
        if (connection == null && gameOverMessage == null) {
            lobbyStatusLabel.setText("연결이 끊겼습니다.");
            return;
        }
        gameScreenShown = true;
        displaySeconds = 30;
        JPanel root = WordLinkUI.page(new BorderLayout(0, 12));
        root.add(WordLinkUI.header("끝말잇기", nickname + " 님"), BorderLayout.NORTH);
        playerStrip = new JPanel(new GridLayout(0, 1, 0, 8));
        playerStrip.setOpaque(false);

        updatePlayerStrip();

        // 참가자는 왼쪽, 현재 단어는 가운데, 단어 기록은 아래에 배치한다.
        JPanel board = WordLinkUI.paper(new BorderLayout(0, 12), 16);
        turnLabel = WordLinkUI.label("차례 대기 중", 19, Font.BOLD, WordLinkUI.ACCENT);
        timeLabel = WordLinkUI.label("남은 시간: 30초", 20, Font.BOLD, WordLinkUI.ACCENT);
        countLabel = WordLinkUI.label("이어진 횟수: " + Math.max(0, wordHistory.size() - 1) + "회", 17, Font.BOLD, WordLinkUI.INK);
        JPanel metrics = WordLinkUI.transparent(new BorderLayout(0, 8));
        JPanel numbers = WordLinkUI.transparent(new BorderLayout());
        numbers.add(timeLabel, BorderLayout.WEST);
        numbers.add(countLabel, BorderLayout.EAST);
        timeBar = new JProgressBar(0, 30);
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
        footer.add(WordLinkUI.label("연습 모드 · 시간 제한 미적용", 11, Font.PLAIN, WordLinkUI.MUTED), BorderLayout.WEST);
        footer.add(surrenderButton, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);
        changeScreen(root);
        frame.setMinimumSize(new Dimension(650, 560));
        frame.setSize(760, 660);
        // 대기실에서 받은 첫 차례는 저장만 하고, 시작 버튼을 누른 뒤 30초를 센다.
        if (gameOverMessage == null && !currentTurnName.isEmpty()) resetVisualTimer();
        updateTurnDisplay();
    }

    /** 현재 서버가 승인한 단어만 기록하므로, 임시 입력을 카운트하지 않는다. */
    private void submitWord() {
        if (!myTurn || waitingForWordResult || gameOverMessage != null) return;
        String word = wordField.getText().trim();
        if (word.isEmpty()) {
            gameStatusLabel.setText("단어를 입력해 주세요.");
            return;
        }
        waitingForWordResult = true;
        submitButton.setEnabled(false);
        gameStatusLabel.setText("확인 중…");
        sendAsync("/WORD " + word);
    }

    // /QUIT는 퇴장 요청이다. 다인용 기권 판정은 서버 연동 후 추가한다.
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

    /** 서버에서 받은 문자열을 UI에 적용한다. 이 메서드는 EDT에서 호출된다. */
    private void handleServerMessage(String msg) {
        if (closing || gameOverMessage != null) return;
        if (msg.equals("/PLAYERS") || msg.startsWith("/PLAYERS ")) {
            // 서버가 보낸 전체 명단으로 교체한다. 퇴장한 이름도 자동으로 사라진다.
            hasFullRoster = true;
            observedNames.clear();
            String names = msg.substring("/PLAYERS".length()).trim();
            if (!names.isEmpty()) {
                for (String name : names.split("\\s+")) observedNames.add(name);
            }
            refreshObservedPlayers();
        } else if (msg.startsWith("/TURN ")) {
            // 서버 응답 예: /TURN player2 과 (또는 두음법칙의 복수 시작 글자)
            String[] parts = msg.split(" ", 3);
            if (parts.length < 2) return;
            currentTurnName = parts[1];
            requiredStart = parts.length > 2 ? parts[2] : "";
            myTurn = nickname.equals(currentTurnName);
            waitingForWordResult = false;
            if (!hasFullRoster) observedNames.add(currentTurnName);
            refreshObservedPlayers();
            // 대기실에서는 차례 정보만 저장하고, 게임 화면에서만 타이머를 시작한다.
            if (gameScreenShown) resetVisualTimer();
            updateTurnDisplay();
            if (!gameScreenShown && lobbyStatusLabel != null) {
                lobbyStatusLabel.setText("게임을 시작할 수 있습니다.");
            }
        } else if (msg.startsWith("/WORD_OK ")) {
            // 서버에서 승인되었을 때만 단어 기록과 횟수 변경.
            String[] parts = msg.split(" ", 3);
            if (parts.length < 3) return;
            if (!hasFullRoster) observedNames.add(parts[1]);
            refreshObservedPlayers();
            currentWord = parts[2];
            wordHistory.add(parts[1] + " : " + currentWord);
            if (gameScreenShown) {
                wordLabel.setText(currentWord);
                historyArea.append(parts[1] + " : " + currentWord + "\n");
                historyArea.setCaretPosition(historyArea.getDocument().getLength());
                countLabel.setText("이어진 횟수: " + Math.max(0, wordHistory.size() - 1) + "회");
                if (nickname.equals(parts[1])) wordField.setText("");
                submitButton.setEnabled(false); // 다음 /TURN을 기다린 뒤 버튼 활성화
            }
            waitingForWordResult = false;
            myTurn = false; // 다음 /TURN 수신 전에는 다시 제출하지 않는다.
        } else if (msg.startsWith("/WORD_FAIL")) {
            waitingForWordResult = false;
            if (gameScreenShown) {
                submitButton.setEnabled(myTurn && gameOverMessage == null);
                gameStatusLabel.setText(explainReason(msg));
            }
        } else if (msg.startsWith("/GAME_OVER")) {
            gameOverMessage = msg.substring("/GAME_OVER".length()).trim();
            currentTurnName = "";
            myTurn = false;
            displayTimer.stop();
            if (gameScreenShown) {
                submitButton.setEnabled(false);
                turnLabel.setText("게임 종료");
                updatePlayerStrip();
                gameStatusLabel.setText(endMessage());
            } else if (lobbyStatusLabel != null) {
                lobbyStatusLabel.setText(endMessage());
            }
        } else if (msg.startsWith("/CHAT ")) {
            if (gameScreenShown) historyArea.append("[채팅] " + msg.substring(6) + "\n");
        }
    }

    /** /TURN 수신 시 화면과 입력 가능 여부를 바꾼다. */
    private void updateTurnDisplay() {
        if (!gameScreenShown) return;
        if (gameOverMessage != null) {
            turnLabel.setText("게임 종료");
            submitButton.setEnabled(false);
            gameStatusLabel.setText(endMessage());
            return;
        }
        turnLabel.setText(myTurn ? "내 차례" : currentTurnName.isEmpty() ? "차례 대기 중" : currentTurnName + "님의 차례");
        turnLabel.setForeground(myTurn ? WordLinkUI.ACCENT : WordLinkUI.MUTED);
        if (myTurn) {
            gameStatusLabel.setText(requiredStart.isEmpty() ? "첫 단어를 입력해 주세요."
                : "'" + requiredStart + "'로 시작하는 단어를 입력해 주세요.");
            wordField.requestFocusInWindow();
        } else {
            gameStatusLabel.setText("상대방의 차례입니다.");
        }
        submitButton.setEnabled(myTurn && !waitingForWordResult);
        updateTimeLabel();
    }

    // 표시용 타이머: 0초가 되어도 서버 대신 패배를 판정하지 않는다.
    private void resetVisualTimer() {
        displaySeconds = 30;
        updateTimeLabel();
        displayTimer.restart();
    }

    private void tickTimer() {
        if (displaySeconds > 0) displaySeconds--;
        updateTimeLabel();
        if (displaySeconds == 0) {
            displayTimer.stop();
            if (gameScreenShown && myTurn) {
                gameStatusLabel.setText("시간이 지났습니다. 계속 입력할 수 있습니다.");
            }
        }
    }

    // 10초 이하일 때만 색을 바꾸어 남은 시간을 쉽게 확인할 수 있게 한다.
    private void updateTimeLabel() {
        if (timeLabel == null) return;
        timeLabel.setText("남은 시간: " + displaySeconds + "초");
        timeLabel.setForeground(displaySeconds <= 10 ? WordLinkUI.WARNING : WordLinkUI.ACCENT);
        timeBar.setValue(displaySeconds);
        timeBar.setForeground(displaySeconds <= 10 ? WordLinkUI.WARNING : WordLinkUI.SKY);
    }

    private String endMessage() {
        if (gameOverMessage.startsWith("LEFT ")) {
            return gameOverMessage.substring(5) + "님이 나갔습니다. 게임이 종료되었습니다.";
        }
        return "게임이 종료되었습니다.";
    }

    private void connectionError(boolean wasJoined, String error) {
        if (closing) return;
        System.err.println("연결 오류: " + error);
        if (!wasJoined) {
            joinButton.setEnabled(true);
            loginStatusLabel.setText("접속하지 못했습니다. 다시 시도해 주세요.");
        } else {
            myTurn = false;
            displayTimer.stop();
            if (gameScreenShown) {
                submitButton.setEnabled(false);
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
            case "INVALID_NAME": return "닉네임은 공백 없이 2~10자로 입력해 주세요.";
            case "DUPLICATE_NAME": return "이미 등록된 닉네임입니다.";
            case "NOT_YOUR_TURN": return "내 차례가 아닙니다.";
            case "TOO_SHORT": return "두 글자 이상 입력해 주세요.";
            case "WRONG_START": return "앞 단어와 이어지지 않습니다.";
            case "NOT_IN_DICT": return "단어 사전에 없는 단어입니다.";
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
