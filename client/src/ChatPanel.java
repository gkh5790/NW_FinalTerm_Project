
import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * 실시간 채팅 화면
 * 일반 채팅과 시스템 알림을 시간 및 색상으로 구분한다.
 */
final class ChatPanel extends JPanel {

    private final JTextPane messages = new JTextPane();

    private final JTextField input =
            WordLinkUI.field();

    private final JButton send =
            WordLinkUI.button("전송", true);

    private final DateTimeFormatter clock =
            DateTimeFormatter.ofPattern("HH:mm");

    ChatPanel(Consumer<String> onSend) {

        super(new BorderLayout());
        setOpaque(false);

        JPanel card = WordLinkUI.paper(
                new BorderLayout(0, 8), 14
        );

        card.add(
                WordLinkUI.label(
                        "실시간 채팅",
                        16,
                        Font.BOLD,
                        WordLinkUI.INK
                ),
                BorderLayout.NORTH
        );

        // 채팅 기록 영역
        messages.setEditable(false);

        messages.setFont(new Font(
                WordLinkUI.FONT, Font.PLAIN, 14
        ));

        messages.setBackground(WordLinkUI.PALE);

        messages.setMargin(
                new Insets(8, 10, 8, 10)
        );

        JScrollPane scroll = new JScrollPane(messages);

        scroll.setBorder(
                BorderFactory.createEmptyBorder()
        );

        card.add(scroll, BorderLayout.CENTER);

        // 채팅 입력창과 전송 버튼
        JPanel row = WordLinkUI.transparent(
                new BorderLayout(6, 0)
        );

        row.add(input, BorderLayout.CENTER);
        row.add(send, BorderLayout.EAST);

        card.add(row, BorderLayout.SOUTH);
        add(card);

        input.setToolTipText(
                "채팅 메시지 (최대 200자)"
        );

        send.addActionListener(e -> {

            String text = input.getText().trim();

            if (text.isEmpty()) return;

            if (text.length() > 200) {

                JOptionPane.showMessageDialog(
                        this,
                        "채팅은 200자까지 입력할 수 있습니다."
                );

                return;
            }

            onSend.accept(text);
            input.setText("");
        });

        // Enter 키로도 메시지를 전송할 수 있다.
        input.addActionListener(e -> send.doClick());
    }

    // 일반 채팅
    void append(String name, String text) {
        addLine(
                name + " : " + text,
                WordLinkUI.INK,
                false
        );
    }

    // 입장, 퇴장, 방장 변경 등 시스템 알림
    void system(String text) {
        addLine(
                "[알림] " + text,
                WordLinkUI.MUTED,
                true
        );
    }

    // 채팅 내용에 시간과 글자 스타일을 적용한다.
    private void addLine(
            String text,
            Color color,
            boolean bold
    ) {

        StyledDocument doc =
                messages.getStyledDocument();

        SimpleAttributeSet style =
                new SimpleAttributeSet();

        StyleConstants.setFontFamily(
                style, WordLinkUI.FONT
        );

        StyleConstants.setFontSize(style, 14);
        StyleConstants.setForeground(style, color);
        StyleConstants.setBold(style, bold);

        try {

            doc.insertString(
                    doc.getLength(),
                    "[" + LocalTime.now().format(clock)
                            + "] " + text + "\n",
                    style
            );

            // 채팅 기록이 무한히 증가하는 것을 방지한다.
            if (doc.getLength() > 30000) {
                doc.remove(0, 5000);
            }

            messages.setCaretPosition(
                    doc.getLength()
            );

        } catch (BadLocationException ignored) {
        }
    }

    void setConnected(boolean connected) {
        input.setEnabled(connected);
        send.setEnabled(connected);
    }
}
