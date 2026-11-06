
import javax.swing.*;
import java.awt.*;
import java.util.HashSet;
import java.util.Set;

public class WordLinkClient {

    private JFrame frame;
    private String nickname;
    private String currentWord = "사과";

    private Set<String> usedWords = new HashSet<>();

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            new WordLinkClient().showLogin();
        });
    }

    // 1. 닉네임 입력 화면
    public void showLogin() {
        frame = new JFrame("WordLink - 끝말잇기");
        frame.setSize(500, 450);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLocationRelativeTo(null);

        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(
            BorderFactory.createEmptyBorder(30, 40, 30, 40)
        );

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        gbc.insets = new Insets(10, 0, 10, 0);

        JLabel title = new JLabel(
            "WordLink - 끝말잇기 게임",
            SwingConstants.CENTER
        );
        title.setFont(new Font("SansSerif", Font.BOLD, 20));

        JTextField nicknameField = new JTextField();
        nicknameField.setPreferredSize(new Dimension(300, 35));

        JButton joinButton = new JButton("게임 입장");
        joinButton.setPreferredSize(new Dimension(300, 40));

        JLabel statusLabel = new JLabel(
            "닉네임을 입력하세요.",
            SwingConstants.CENTER
        );

        joinButton.addActionListener(e -> {
            nickname = nicknameField.getText().trim();

            if (nickname.isEmpty()) {
                statusLabel.setText("닉네임을 입력해주세요!");
            } else {
                showWaitingRoom();
            }
        });

        gbc.gridy = 0;
        panel.add(title, gbc);

        gbc.gridy = 1;
        panel.add(nicknameField, gbc);

        gbc.gridy = 2;
        panel.add(joinButton, gbc);

        gbc.gridy = 3;
        panel.add(statusLabel, gbc);

        frame.setContentPane(panel);
        frame.setVisible(true);
    }

    // 2. 게임 대기실
    public void showWaitingRoom() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(
            BorderFactory.createEmptyBorder(30, 40, 30, 40)
        );

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        gbc.insets = new Insets(12, 0, 12, 0);

        JLabel title = new JLabel(
            "게임 대기실",
            SwingConstants.CENTER
        );
        title.setFont(new Font("SansSerif", Font.BOLD, 22));

        JLabel playerLabel = new JLabel(
            nickname + "님 환영합니다!",
            SwingConstants.CENTER
        );

        JLabel waitingLabel = new JLabel(
            "상대방을 기다리는 중...",
            SwingConstants.CENTER
        );

        JButton testButton = new JButton("게임 화면 테스트");
        testButton.setPreferredSize(new Dimension(300, 40));

        testButton.addActionListener(e -> showGame());

        gbc.gridy = 0;
        panel.add(title, gbc);

        gbc.gridy = 1;
        panel.add(playerLabel, gbc);

        gbc.gridy = 2;
        panel.add(waitingLabel, gbc);

        gbc.gridy = 3;
        panel.add(testButton, gbc);

        changeScreen(panel);
    }

    // 3. 끝말잇기 게임 화면
    public void showGame() {

        currentWord = "사과";
        usedWords.clear();
        usedWords.add(currentWord);

        JPanel panel = new JPanel(new BorderLayout(10, 15));
        panel.setBorder(
            BorderFactory.createEmptyBorder(20, 30, 20, 30)
        );

        JLabel title = new JLabel(
            "WordLink - 끝말잇기",
            SwingConstants.CENTER
        );
        title.setFont(new Font("SansSerif", Font.BOLD, 20));

        JLabel playerLabel = new JLabel(
            "플레이어: " + nickname,
            SwingConstants.CENTER
        );

        JLabel wordLabel = new JLabel(
            "현재 단어: " + currentWord,
            SwingConstants.CENTER
        );
        wordLabel.setFont(new Font("SansSerif", Font.BOLD, 18));

        JTextArea historyArea = new JTextArea();
        historyArea.setEditable(false);
        historyArea.setFont(new Font("SansSerif", Font.PLAIN, 15));
        historyArea.setMargin(new Insets(10, 10, 10, 10));
        historyArea.setText("사용한 단어:\n" + currentWord + "\n");

        JScrollPane scrollPane = new JScrollPane(historyArea);

        JTextField wordField = new JTextField();
        wordField.setPreferredSize(new Dimension(300, 35));

        JButton submitButton = new JButton("제출");
        submitButton.setPreferredSize(new Dimension(80, 35));

        JLabel statusLabel = new JLabel(
            "단어를 입력하세요.",
            SwingConstants.CENTER
        );

        // 단어 제출 기능
        submitButton.addActionListener(e -> {

            String newWord = wordField.getText().trim();

            if (newWord.isEmpty()) {
                statusLabel.setText("단어를 입력해주세요!");
                return;
            }

            if (newWord.length() < 2) {
                statusLabel.setText("두 글자 이상 입력해주세요!");
                return;
            }

            String lastChar = currentWord.substring(
                currentWord.length() - 1
            );

            if (!newWord.startsWith(lastChar)) {
                statusLabel.setText(
                    "'" + lastChar + "'로 시작해야 합니다!"
                );
                return;
            }

            if (usedWords.contains(newWord)) {
                statusLabel.setText("이미 사용한 단어입니다!");
                return;
            }

            currentWord = newWord;
            usedWords.add(newWord);

            wordLabel.setText("현재 단어: " + currentWord);
            historyArea.append(currentWord + "\n");

            statusLabel.setText("단어 입력 완료!");
            wordField.setText("");
        });

        // 엔터키로도 단어 제출
        wordField.addActionListener(e -> submitButton.doClick());

        JPanel topPanel = new JPanel(new GridLayout(3, 1, 5, 5));
        topPanel.add(title);
        topPanel.add(playerLabel);
        topPanel.add(wordLabel);

        JPanel inputPanel = new JPanel(new BorderLayout(10, 0));
        inputPanel.add(wordField, BorderLayout.CENTER);
        inputPanel.add(submitButton, BorderLayout.EAST);

        JPanel bottomPanel = new JPanel(new GridLayout(2, 1, 5, 5));
        bottomPanel.add(inputPanel);
        bottomPanel.add(statusLabel);

        panel.add(topPanel, BorderLayout.NORTH);
        panel.add(scrollPane, BorderLayout.CENTER);
        panel.add(bottomPanel, BorderLayout.SOUTH);

        changeScreen(panel);
    }

    // 화면 전환 공통 메서드
    private void changeScreen(JPanel panel) {
        frame.setContentPane(panel);
        frame.revalidate();
        frame.repaint();
    }
}
