import javax.swing.*;
import java.awt.*;

/** WordLink의 색상, 폰트, 공통 컴포넌트와 로고를 관리한다. */
final class WordLinkUI {
    private WordLinkUI() {}

    // 화면 전체에서 공통으로 사용하는 색상과 여백.
    static final Color NAVY = new Color(18, 47, 92);
    static final Color ACCENT = new Color(24, 107, 183);
    static final Color LIME = new Color(218, 248, 47);
    static final Color SKY = new Color(81, 191, 239);
    static final Color BG = new Color(249, 248, 244);
    static final Color INK = new Color(16, 39, 75);
    static final Color LINE = new Color(218, 229, 242);
    static final Color PAPER = Color.WHITE;
    static final Color PALE = new Color(234, 245, 255);
    static final Color MUTED = new Color(88, 107, 133);
    static final Color WARNING = new Color(196, 61, 46);
    // 둥근 한글 폰트가 설치되어 있으면 사용하고, 없으면 운영체제 기본 한글 폰트 사용.
    static final String FONT = chooseFont();

    // 공통 UI 메서드: 색상, 여백, 폰트 설정을 한 곳에서 관리한다.
    static JPanel page(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setBackground(BG);
        panel.setBorder(BorderFactory.createEmptyBorder(20, 22, 18, 22));
        return panel;
    }

    // 둥근 카드와 버튼은 Swing 기본 컴포넌트 위에 직접 그린다.
    static JPanel paper(LayoutManager layout, int padding) {
        JPanel panel = new RoundPanel(layout, PAPER, LINE, 22);
        panel.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));
        return panel;
    }

    private static String chooseFont() {
        java.util.Set<String> fonts = new java.util.HashSet<>(java.util.Arrays.asList(
            GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String name : new String[]{"NanumSquareRound", "나눔스퀘어라운드", "Apple SD Gothic Neo", "Malgun Gothic", "맑은 고딕"}) {
            if (fonts.contains(name)) return name;
        }
        return "SansSerif";
    }

    static JLabel label(String text, int size, int style, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(new Font(FONT, style, size));
        label.setForeground(color);
        return label;
    }

    static JPanel header(String title, String subtitle) {
        JPanel panel = new RoundPanel(new BorderLayout(8, 0), NAVY, null, 24);
        panel.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        left.setOpaque(false);
        left.add(label("Word", 25, Font.BOLD, PAPER));
        left.add(label("Link", 25, Font.BOLD, LIME));
        left.add(label("  " + title, 14, Font.BOLD, PAPER));
        panel.add(left, BorderLayout.WEST);
        panel.add(label(subtitle, 13, Font.PLAIN, PAPER), BorderLayout.EAST);
        return panel;
    }

    static JTextField field() {
        JTextField field = new JTextField() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D a = smooth(g);
                a.setColor(PAPER); a.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
                a.setColor(isFocusOwner() ? ACCENT : LINE);
                a.drawRoundRect(0, 0, getWidth()-1, getHeight()-1, 16, 16);
                a.dispose(); super.paintComponent(g);
            }
        };
        field.setOpaque(false);
        field.setFont(new Font(FONT, Font.PLAIN, 16));
        field.setForeground(INK);
        field.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        return field;
    }

    static JButton button(String text, boolean primary) {
        JButton button = new JButton(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D a = smooth(g);
                Color fill = !isEnabled() ? LINE : primary ? LIME : PAPER;
                if (isEnabled() && getModel().isArmed()) fill = fill.darker();
                a.setColor(fill); a.fillRoundRect(0, 0, getWidth(), getHeight(), 24, 24);
                if (!primary || isFocusOwner()) {
                    a.setColor(isFocusOwner() ? ACCENT : LINE);
                    a.drawRoundRect(0, 0, getWidth()-1, getHeight()-1, 24, 24);
                }
                a.dispose(); super.paintComponent(g);
            }
        };
        button.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setFocusPainted(false);
        button.setFont(new Font(FONT, Font.BOLD, 15));
        button.setForeground(INK);
        button.setBorder(BorderFactory.createEmptyBorder(12, 18, 12, 18));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    private static Graphics2D smooth(Graphics g) {
        Graphics2D a = (Graphics2D) g.create();
        a.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        a.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return a;
    }

    static class RoundPanel extends JPanel {
        private final Color fill, line;
        private final int arc;
        RoundPanel(LayoutManager layout, Color fill, Color line, int arc) {
            super(layout); this.fill = fill; this.line = line; this.arc = arc;
            setOpaque(false);
        }
        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D a = smooth(g);
            a.setColor(fill); a.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
            if (line != null) { a.setColor(line); a.drawRoundRect(0, 0, getWidth()-1, getHeight()-1, arc, arc); }
            a.dispose();
        }
    }

    // 말풍선과 얼굴을 도형으로 그려 이미지 파일 없이 로고를 표시한다.
    static class BrandArt extends JComponent {
        @Override protected void paintComponent(Graphics g) {
            Graphics2D a = smooth(g);
            int w = getWidth(), h = getHeight();
            a.setColor(NAVY); a.fillRoundRect(0, 0, w, h, 32, 32);
            a.setClip(new java.awt.geom.RoundRectangle2D.Double(0,0,w,h,32,32));
            a.setColor(SKY); a.fillOval(-45, h-58, 150, 115); a.fillOval(w-95,h-73,150,140);
            a.setColor(LIME); a.fillOval(w-65,-45,120,87);
            int cx=w/2, y=Math.max(15,h/2-112);
            a.setColor(LIME); a.fillRoundRect(cx+3,y+18,78,55,40,40);
            a.fillPolygon(new int[]{cx+55,cx+71,cx+60}, new int[]{y+64,y+82,y+62},3);
            a.setColor(PAPER); a.fillRoundRect(cx-82,y,92,62,42,42);
            a.fillPolygon(new int[]{cx-59,cx-73,cx-48},new int[]{y+51,y+72,y+53},3);
            a.setColor(NAVY); for(int i=0;i<3;i++) a.fillOval(cx-62+i*22,y+26,9,9);
            a.fillOval(cx+23,y+42,7,7); a.fillOval(cx+49,y+42,7,7);
            a.setStroke(new BasicStroke(2.5f)); a.drawArc(cx+32,y+45,13,10,190,160);
            Font logo = new Font(FONT,Font.BOLD,42); a.setFont(logo);
            FontMetrics fm=a.getFontMetrics(); int x=(w-fm.stringWidth("WordLink"))/2;
            a.setColor(PAPER); a.drawString("Word",x,y+122);
            a.setColor(LIME); a.drawString("Link",x+fm.stringWidth("Word"),y+122);
            a.setFont(new Font(FONT,Font.BOLD,22));
            drawCentered(a,"끝말잇기",w,y+155,PAPER);
            a.setFont(new Font(FONT,Font.PLAIN,13));
            drawCentered(a,"단어로 이어지는 실시간 끝말잇기!",w,y+181,PAPER);
            a.dispose();
        }
    }
    private static void drawCentered(Graphics2D a,String text,int w,int y,Color c) {
        a.setColor(c); a.drawString(text,(w-a.getFontMetrics().stringWidth(text))/2,y);
    }
    static class Avatar extends JComponent {
        private final int index;
        Avatar(int index) { this.index=index; setPreferredSize(new Dimension(34,34)); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D a=smooth(g); Color[] colors={SKY,LIME,new Color(182,206,255),new Color(255,211,116)};
            int y=(getHeight()-28)/2;
            a.setColor(colors[index%colors.length]); a.fillOval(2,y,28,28);
            a.setColor(PAPER); a.fillOval(11,y+5,10,10); a.fillRoundRect(8,y+16,16,10,10,10);
            a.dispose();
        }
    }

    static GridBagConstraints baseGrid() {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.weightx = 1.0;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(6, 0, 6, 0);
        return g;
    }

    static void addGridRow(JPanel panel, GridBagConstraints g, int row, Component component) {
        g.gridy = row;
        panel.add(component, g);
    }

    static JLabel centerLabel(String text, int size, int fontStyle, Color color) {
        JLabel result = label(text, size, fontStyle, color);
        result.setHorizontalAlignment(SwingConstants.CENTER);
        return result;
    }

    static JPanel transparent(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

}
