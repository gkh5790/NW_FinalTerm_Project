import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;

/**
 * WordLink 클라이언트 GUI.
 * 서버가 단어의 유효성과 차례를 최종 결정하므로, 클라이언트는
 * 입력을 서버로 전달하고 서버의 결과를 화면에 표시하는 역할을 한다.
 */
public class WordLinkClient {

    // 서버와 같은 컴퓨터에서 테스트할 때는 127.0.0.1 사용.
    // 다른 컴퓨터에서 서버를 실행한다면 HOST를 그 컴퓨터의 IP로 수정.
    private static final String HOST = "127.0.0.1";
    private static final int PORT = 30000;

    private JFrame frame;
    private String nickname;
    private volatile ClientConnection connection;
    private volatile boolean closing = false;

    // 로그인 화면에서 사용하는 컴포넌트
    private JButton joinButton;
    private JLabel loginStatusLabel;

    // 대기실·게임 화면에서 사용하는 컴포넌트
    private JLabel waitingStatusLabel;
    private JLabel currentWordLabel;
    private JLabel turnLabel;
    private JLabel gameStatusLabel;
    private JTextArea historyArea;
    private JTextField wordField;
    private JButton submitButton;

    private boolean joined = false;
    private boolean gameScreenShown = false;
    private boolean myTurn = false;
    private boolean waitingForWordResult = false;

    public static void main(String[] args) {
        // Swing UI는 이벤트 처리 스레드(EDT)에서 생성한다.
        SwingUtilities.invokeLater(() -> new WordLinkClient().showLogin());
    }

    // 1. 닉네임 입력 화면
    public void showLogin() {
        frame = new JFrame("WordLink - 끝말잇기");
        frame.setSize(560, 540);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        // 창을 닫을 때 서버에도 퇴장 메시지를 전송한다.
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closing = true;
                ClientConnection c = connection;
                if (c != null) {
                    try {
                        c.send("/QUIT");
                        c.close();
                    } catch (IOException ignored) {
                        // 창을 닫는 중이므로 연결 종료 오류는 무시한다.
                    }
                }
            }
        });

        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(35, 45, 35, 45));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(10, 0, 10, 0);

        JLabel title = new JLabel("WordLink - 끝말잇기 게임", SwingConstants.CENTER);
        title.setFont(new Font("SansSerif", Font.BOLD, 22));
        JTextField nicknameField = new JTextField();
        nicknameField.setPreferredSize(new Dimension(300, 36));
        joinButton = new JButton("게임 입장");
        joinButton.setPreferredSize(new Dimension(300, 40));
        loginStatusLabel = new JLabel("닉네임을 입력하세요 (2~10자)", SwingConstants.CENTER);

        joinButton.addActionListener(e -> {
            String input = nicknameField.getText().trim();
            // 서버 규칙: 2~10자, 공백은 사용할 수 없다.
            if (input.length() < 2 || input.length() > 10 || input.matches(".*\\s+.*")) {
                loginStatusLabel.setText("닉네임은 공백 없이 2~10자로 입력하세요.");
                return;
            }
            nickname = input;
            connectAndJoin();
        });
        nicknameField.addActionListener(e -> joinButton.doClick());

        gbc.gridy = 0;
        panel.add(title, gbc);
        gbc.gridy = 1;
        panel.add(nicknameField, gbc);
        gbc.gridy = 2;
        panel.add(joinButton, gbc);
        gbc.gridy = 3;
        panel.add(loginStatusLabel, gbc);

        changeScreen(panel);
        frame.setVisible(true);
    }

    // 2. TCP 접속 + 닉네임 등록.
    // connect() / receive()는 응답을 기다릴 수 있으므로 GUI 밖의 스레드에서 실행.
    private void connectAndJoin() {
        joinButton.setEnabled(false);
        loginStatusLabel.setText("서버에 연결하는 중...");

        Thread networkThread = new Thread(() -> {
            ClientConnection c = new ClientConnection();
            boolean accepted = false;
            try {
                c.connect(HOST, PORT);

                // 팀원 서버의 JOIN 명령 형식: /JOIN 닉네임
                c.send("/JOIN " + nickname);
                String reply = c.receive();

                // JOIN_OK가 와야 실제로 서버 입장이 승인된 것이다.
                if (!reply.startsWith("/JOIN_OK")) {
                    final String result = reply;
                    SwingUtilities.invokeLater(() -> {
                        joinButton.setEnabled(true);
                        loginStatusLabel.setText("입장 실패: " + explainReason(result));
                    });
                    return;
                }

                accepted = true;
                connection = c;
                SwingUtilities.invokeLater(this::showWaitingRoom);

                // 연결이 유지되는 동안 서버의 모든 알림을 계속 받는다.
                while (true) {
                    String message = c.receive();
                    SwingUtilities.invokeLater(() -> handleServerMessage(message));
                }
            } catch (IOException e) {
                final boolean wasAccepted = accepted;
                final String error = e.getMessage();
                if (!closing) {
                    SwingUtilities.invokeLater(() -> showConnectionError(wasAccepted, error));
                }
            } finally {
                try {
                    c.close();
                } catch (IOException ignored) {
                }
            }
        }, "wordlink-network");
        networkThread.setDaemon(true);
        networkThread.start();
    }

    // 3. 서버가 입장을 승인한 뒤 표시하는 대기실
    private void showWaitingRoom() {
        joined = true;
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(35, 45, 35, 45));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(15, 0, 15, 0);

        JLabel title = new JLabel("게임 대기실", SwingConstants.CENTER);
        title.setFont(new Font("SansSerif", Font.BOLD, 22));
        JLabel playerLabel = new JLabel(nickname + "님, 서버에 접속했습니다.", SwingConstants.CENTER);
        waitingStatusLabel = new JLabel("서버의 차례 안내를 기다리는 중...", SwingConstants.CENTER);

        gbc.gridy = 0;
        panel.add(title, gbc);
        gbc.gridy = 1;
        panel.add(playerLabel, gbc);
        gbc.gridy = 2;
        panel.add(waitingStatusLabel, gbc);
        changeScreen(panel);
    }

    // 4. 서버에서 /TURN 알림을 받으면 게임 화면으로 전환한다.
    private void showGame() {
        gameScreenShown = true;

        JPanel panel = new JPanel(new BorderLayout(10, 15));
        panel.setBorder(BorderFactory.createEmptyBorder(20, 30, 20, 30));

        JLabel title = new JLabel("WordLink - 끝말잇기", SwingConstants.CENTER);
        title.setFont(new Font("SansSerif", Font.BOLD, 21));
        JLabel playerLabel = new JLabel("플레이어: " + nickname, SwingConstants.CENTER);
        turnLabel = new JLabel("차례 확인 중...", SwingConstants.CENTER);
        currentWordLabel = new JLabel("현재 단어: (아직 없음)", SwingConstants.CENTER);
        currentWordLabel.setFont(new Font("SansSerif", Font.BOLD, 18));

        JPanel top = new JPanel(new GridLayout(4, 1, 5, 5));
        top.add(title);
        top.add(playerLabel);
        top.add(turnLabel);
        top.add(currentWordLabel);

        historyArea = new JTextArea();
        historyArea.setEditable(false);
        historyArea.setFont(new Font("SansSerif", Font.PLAIN, 15));
        historyArea.setMargin(new Insets(12, 12, 12, 12));

        wordField = new JTextField();
        wordField.setPreferredSize(new Dimension(300, 36));
        submitButton = new JButton("제출");
        submitButton.setPreferredSize(new Dimension(85, 36));
        submitButton.setEnabled(false); // 내 차례라는 서버 알림이 올 때만 활성화
        gameStatusLabel = new JLabel("서버의 안내를 기다리는 중...", SwingConstants.CENTER);

        submitButton.addActionListener(e -> sendWord());
        wordField.addActionListener(e -> {
            if (submitButton.isEnabled()) submitButton.doClick();
        });

        JPanel entry = new JPanel(new BorderLayout(8, 0));
        entry.add(wordField, BorderLayout.CENTER);
        entry.add(submitButton, BorderLayout.EAST);

        JPanel bottom = new JPanel(new GridLayout(2, 1, 5, 5));
        bottom.add(entry);
        bottom.add(gameStatusLabel);

        panel.add(top, BorderLayout.NORTH);
        panel.add(new JScrollPane(historyArea), BorderLayout.CENTER);
        panel.add(bottom, BorderLayout.SOUTH);
        changeScreen(panel);
    }

    // 5. 사용자가 단어를 제출하면 /WORD 단어 형식으로 서버에 전송.
    // 규칙 판정과 기록 추가는 서버의 /WORD_OK를 받은 뒤에만 수행한다.
    private void sendWord() {
        String word = wordField.getText().trim();
        if (word.isEmpty()) {
            gameStatusLabel.setText("단어를 입력해주세요.");
            return;
        }
        if (!myTurn || waitingForWordResult) return;

        waitingForWordResult = true;
        submitButton.setEnabled(false);
        gameStatusLabel.setText("서버에서 단어를 확인하는 중...");

        // 전송도 네트워크 작업이므로 별도 스레드에서 처리한다.
        new Thread(() -> {
            try {
                connection.send("/WORD " + word);
            } catch (IOException e) {
                SwingUtilities.invokeLater(() -> showConnectionError(true, e.getMessage()));
            }
        }, "wordlink-send").start();
    }

    // 6. 서버에서 전달된 명령에 따라 화면 상태 변경 (EDT에서 실행).
    private void handleServerMessage(String message) {
        if (message.startsWith("/TURN ")) {
            if (!gameScreenShown) showGame();

            // /TURN 닉네임 [시작글자] : 시작글자는 첫 단어에는 없을 수 있음
            String[] parts = message.split(" ", 3);
            if (parts.length < 2) return;
            myTurn = nickname.equals(parts[1]);
            waitingForWordResult = false;
            submitButton.setEnabled(myTurn);
            if (myTurn) {
                turnLabel.setText("내 차례");
                gameStatusLabel.setText(parts.length == 3
                    ? "'" + parts[2] + "'로 시작하는 단어를 입력하세요."
                    : "첫 번째 단어를 입력하세요.");
                wordField.requestFocusInWindow();
            } else {
                turnLabel.setText(parts[1] + "님의 차례");
                gameStatusLabel.setText("상대방이 단어를 입력하는 중...");
            }
        } else if (message.startsWith("/WORD_OK ")) {
            // /WORD_OK 닉네임 단어 : 서버가 승인한 단어만 기록한다.
            String[] parts = message.split(" ", 3);
            if (parts.length < 3) return;
            if (!gameScreenShown) showGame();
            currentWordLabel.setText("현재 단어: " + parts[2]);
            historyArea.append(parts[1] + " : " + parts[2] + "\n");
            historyArea.setCaretPosition(historyArea.getDocument().getLength());
            if (nickname.equals(parts[1])) wordField.setText("");
            waitingForWordResult = false;
            // 직후 서버가 /TURN을 보내므로 차례가 확인될 때까지 잠시 비활성화.
            submitButton.setEnabled(false);
        } else if (message.startsWith("/WORD_FAIL")) {
            // 실패 사유는 입력한 클라이언트에게만 온다.
            waitingForWordResult = false;
            submitButton.setEnabled(myTurn);
            gameStatusLabel.setText("단어 거절: " + explainReason(message));
        } else if (message.startsWith("/GAME_OVER")) {
            myTurn = false;
            waitingForWordResult = false;
            if (submitButton != null) submitButton.setEnabled(false);
            if (gameStatusLabel != null) {
                gameStatusLabel.setText("게임 종료: " + message.substring("/GAME_OVER".length()).trim());
            }
        } else if (message.startsWith("/CHAT ")) {
            // 채팅 입력창은 아직 없지만, 서버 채팅 메시지는 기록창에서 볼 수 있다.
            if (historyArea != null) historyArea.append("[채팅] " + message.substring(6) + "\n");
        }
    }

    // 7. 서버가 보내는 오류 코드를 사용자에게 알아보기 쉽게 표시.
    private String explainReason(String message) {
        String reason = message.replaceFirst("^/JOIN_FAIL\\s*", "")
                               .replaceFirst("^/WORD_FAIL\\s*", "").trim();
        switch (reason) {
            case "INVALID_NAME": return "닉네임은 공백 없이 2~10자로 입력하세요.";
            case "DUPLICATE_NAME": return "이미 사용 중인 닉네임입니다.";
            case "NOT_YOUR_TURN": return "아직 내 차례가 아닙니다.";
            case "TOO_SHORT": return "두 글자 이상 입력하세요.";
            case "WRONG_START": return "이전 단어의 끝 글자와 이어지지 않습니다.";
            case "NOT_IN_DICT": return "단어 사전에 없는 단어입니다.";
            case "ALREADY_USED": return "이미 사용한 단어입니다.";
            case "GAME_ENDED": return "이미 끝난 게임입니다.";
            default: return reason;
        }
    }

    // 8. 서버 연결이 끊어진 경우 UI를 안전하게 비활성화.
    private void showConnectionError(boolean wasJoined, String error) {
        if (!wasJoined) {
            joinButton.setEnabled(true);
            loginStatusLabel.setText("서버 연결 실패: " + error);
        } else if (gameScreenShown) {
            myTurn = false;
            if (submitButton != null) submitButton.setEnabled(false);
            if (gameStatusLabel != null) gameStatusLabel.setText("서버 연결 끊김: " + error);
        } else if (waitingStatusLabel != null) {
            waitingStatusLabel.setText("서버 연결 끊김: " + error);
        }
    }

    private void changeScreen(JPanel panel) {
        frame.setContentPane(panel);
        frame.revalidate();
        frame.repaint();
    }
}
