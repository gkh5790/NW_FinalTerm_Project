package server;

/**
 * 끝말잇기 글자 연결 규칙 (두음법칙 포함).
 *
 * 한글 완성형 글자 하나는 (초성, 중성, 종성) 세 부분의 번호로 계산된다.
 *   글자 코드 = 0xAC00('가') + (초성 × 21 + 중성) × 28 + 종성
 * 그래서 코드를 거꾸로 나누면 초성/중성/종성 번호를 얻을 수 있고,
 * 초성만 바꾼 뒤 다시 합치면 두음법칙이 적용된 글자를 만들 수 있다.
 */
public final class WordRule {
	private WordRule() {}

	private static final int BASE = 0xAC00; // '가'
	private static final int LAST = 0xD7A3; // '힣'

	// 초성 번호
	private static final int CHO_N = 2;  // ㄴ
	private static final int CHO_R = 5;  // ㄹ
	private static final int CHO_O = 11; // ㅇ

	// 중성 번호 : ㅑ(2) ㅕ(6) ㅖ(7) ㅛ(12) ㅠ(17) ㅣ(20) → 이 모음 앞의 ㄴ, ㄹ 은 ㅇ 으로 바뀐다
	private static boolean isIYowel(int jung) {
		return jung == 2 || jung == 6 || jung == 7 || jung == 12 || jung == 17 || jung == 20;
	}

	/**
	 * 두음법칙을 적용한 글자를 돌려준다. 바뀔 게 없으면 원래 글자 그대로.
	 *   녀, 뇨, 뉴, 니 → 여, 요, 유, 이   (ㄴ + ㅑㅕㅖㅛㅠㅣ → ㅇ)
	 *   랴, 려, 례, 료, 류, 리 → 야, 여, 예, 요, 유, 이   (ㄹ + ㅑㅕㅖㅛㅠㅣ → ㅇ)
	 *   라, 래, 로, 뢰, 루, 르 → 나, 내, 노, 뇌, 누, 느   (ㄹ + 그 밖의 모음 → ㄴ)
	 * 받침은 그대로 둔다. 예) 력 → 역, 량 → 양, 락 → 낙
	 */
	public static char dueum(char ch) {
		if (ch < BASE || ch > LAST) return ch;
		int code = ch - BASE;
		int cho = code / (21 * 28);
		int jung = (code % (21 * 28)) / 28;
		int jong = code % 28;

		int newCho = cho;
		if (cho == CHO_N && isIYowel(jung)) newCho = CHO_O;
		else if (cho == CHO_R) newCho = isIYowel(jung) ? CHO_O : CHO_N;

		if (newCho == cho) return ch;
		return (char) (BASE + (newCho * 21 + jung) * 28 + jong);
	}

	/** 앞 단어의 마지막 글자 */
	public static char lastChar(String word) {
		return word.charAt(word.length() - 1);
	}

	/** next 가 prev 뒤에 이어질 수 있는지 (끝 글자 그대로, 또는 두음법칙 적용 글자로 시작) */
	public static boolean canFollow(String prev, String next) {
		char last = lastChar(prev);
		char first = next.charAt(0);
		return first == last || first == dueum(last);
	}

	/** 다음 사람이 시작할 수 있는 글자 안내용. 예) "력 역", "과" */
	public static String startChars(String prev) {
		char last = lastChar(prev);
		char d = dueum(last);
		return d == last ? String.valueOf(last) : last + " " + d;
	}
}
