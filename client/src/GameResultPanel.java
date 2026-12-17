
import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;

/**
 * 최종 게임 결과 화면
 * 서버에서 전달받은 점수와 승자 정보를 표시한다.
 */
final class GameResultPanel extends JPanel {

    // 점수 내림차순, 동점이면 성공 단어 수 내림차순
    static List<String> sorted(
            Map<String, Integer> scores,
            Map<String, Integer> counts
    ) {

        List<String> names =
                new ArrayList<>(counts.keySet());

        names.sort(
                Comparator.<String>comparingInt(
                        n -> scores.getOrDefault(n, 0)
                ).reversed()
                .thenComparing(
                        Comparator.<String>comparingInt(
                                n -> counts.getOrDefault(n, 0)
                        ).reversed()
                )
        );

        return names;
    }

    GameResultPanel(
            String me,
            String reason,
            String ender,
            String winners,
            Map<String, Integer> counts,
            Map<String, Integer> scores,
            int total,
            Runnable back,
            Runnable leave
    ) {

        super(new BorderLayout(0, 12));

        setBackground(WordLinkUI.BG);

        setBorder(
                BorderFactory.createEmptyBorder(
                        20, 22, 18, 22
                )
        );

        add(
                WordLinkUI.header("게임 결과", me + " 님"),
                BorderLayout.NORTH
        );

        // 서버에서 받은 승자 목록
        Set<String> won = new HashSet<>(
                Arrays.asList(winners.split(","))
        );

        boolean victory = won.contains(me);

        JPanel card = WordLinkUI.paper(
                new BorderLayout(0, 12), 18
        );

        JPanel summary = WordLinkUI.transparent(
                new GridLayout(0, 1, 0, 6)
        );

        // 승리한 플레이어에게 트로피를 표시한다.
        JLabel resultTitle = WordLinkUI.centerLabel(
                victory ? "승리!" : "패배",
                36,
                Font.BOLD,
                victory
                        ? WordLinkUI.ACCENT
                        : WordLinkUI.INK
        );

        if (victory) {
            resultTitle.setIcon(new TrophyIcon());
            resultTitle.setIconTextGap(12);
        }

        summary.add(resultTitle);

        // 게임 종료 사유
        summary.add(
                WordLinkUI.centerLabel(
                        ender + (
                                reason.equals("TIMEOUT")
                                ? "님의 시간 초과 (-30점)"
                                : "님의 퇴장"
                        ),
                        15,
                        Font.PLAIN,
                        WordLinkUI.MUTED
                )
        );

        // 개인 기록과 전체 참가자의 기록을 구분한다.
        summary.add(
                WordLinkUI.centerLabel(
                        "내 점수: "
                        + scores.getOrDefault(me, 0)
                        + "점   ·   내 단어: "
                        + counts.getOrDefault(me, 0)
                        + "개   ·   전체 인정 단어: "
                        + total
                        + "개   ·   "
                        + Math.max(0, total - 1)
                        + "회 연결",
                        16,
                        Font.BOLD,
                        WordLinkUI.INK
                )
        );

        card.add(summary, BorderLayout.NORTH);

        // 최종 순위 목록
        JPanel rows = WordLinkUI.transparent(
                new GridLayout(0, 1, 0, 8)
        );

        List<String> order = sorted(scores, counts);

        // 퇴장한 참가자는 순위에서 제외하고 마지막에 표시
        if (reason.equals("LEFT")
                && order.remove(ender)) {

            order.add(ender);
        }

        int pos = 0;
        int rank = 0;

        String prev = null;

        for (String n : order) {

            boolean left = reason.equals("LEFT")
                    && n.equals(ender);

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

            JPanel r = new WordLinkUI.RoundPanel(
                    new BorderLayout(8, 0),
                    won.contains(n)
                            ? new Color(240, 255, 162)
                            : WordLinkUI.PALE,
                    WordLinkUI.LINE,
                    16
            );

            r.setBorder(
                    BorderFactory.createEmptyBorder(
                            12, 14, 12, 14
                    )
            );

            JLabel title = WordLinkUI.label(
                    (left ? "퇴장" : rank + "위")
                    + "   " + n
                    + (won.contains(n) ? " · 승리" : ""),
                    16,
                    Font.BOLD,
                    WordLinkUI.INK
            );

            title.putClientProperty(
                    "html.disable", true
            );

            r.add(title, BorderLayout.CENTER);

            r.add(
                    WordLinkUI.label(
                            counts.get(n)
                            + "개  /  "
                            + scores.getOrDefault(n, 0)
                            + "점",
                            17,
                            Font.BOLD,
                            WordLinkUI.ACCENT
                    ),
                    BorderLayout.EAST
            );

            rows.add(r);

            prev = n;
        }

        JPanel stack = WordLinkUI.transparent(
                new BorderLayout()
        );

        stack.add(rows, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(stack);

        scroll.setBorder(
                BorderFactory.createEmptyBorder()
        );

        card.add(scroll, BorderLayout.CENTER);

        // 대기실 복귀 및 로비 이동
        JPanel buttons = WordLinkUI.transparent(
                new GridLayout(1, 2, 10, 0)
        );

        JButton b = WordLinkUI.button(
                "대기실로 돌아가기", true
        );

        JButton l = WordLinkUI.button(
                "로비로 나가기", false
        );

        b.addActionListener(e -> back.run());
        l.addActionListener(e -> leave.run());

        buttons.add(l);
        buttons.add(b);

        card.add(buttons, BorderLayout.SOUTH);

        add(card);
    }

    // 별도의 이미지 파일 없이 트로피를 직접 그린다.
    private static class TrophyIcon implements Icon {

        public int getIconWidth() {
            return 48;
        }

        public int getIconHeight() {
            return 48;
        }

        public void paintIcon(
                Component c,
                Graphics g,
                int x,
                int y
        ) {

            Graphics2D a = (Graphics2D) g.create();

            a.translate(x, y);

            a.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON
            );

            // 트로피 손잡이
            a.setColor(new Color(208, 155, 38));

            a.setStroke(new BasicStroke(3));

            a.drawRoundRect(4, 9, 15, 17, 8, 8);
            a.drawRoundRect(29, 9, 15, 17, 8, 8);

            // 트로피 몸체
            a.setColor(new Color(250, 199, 66));

            a.fillRoundRect(13, 4, 22, 27, 10, 10);
            a.fillRect(21, 27, 6, 12);

            // 받침대
            a.setColor(new Color(208, 155, 38));

            a.fillRoundRect(12, 38, 24, 6, 4, 4);

            a.dispose();
        }
    }
}
