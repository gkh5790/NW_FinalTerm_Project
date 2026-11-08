package server;

public final class Protocol {
	private Protocol() {}

	public static final int PORT = 30000; // 

	// 클라이언트 - 서버 
	public static final String JOIN = "/JOIN";
	public static final String CHAT = "/CHAT";
	public static final String WORD = "/WORD";
	public static final String QUIT = "/QUIT";

	// 서버 - 클라이언트 
	public static final String JOIN_OK   = "/JOIN_OK";
	public static final String JOIN_FAIL = "/JOIN_FAIL";
	public static final String WORD_OK   = "/WORD_OK";
	public static final String WORD_FAIL = "/WORD_FAIL";

	// JOIN_FAIL
	public static final String INVALID_NAME   = "INVALID_NAME";
	public static final String DUPLICATE_NAME = "DUPLICATE_NAME";

	// WORD_FAIL 순서대로 검사
	public static final String TOO_SHORT    = "TOO_SHORT";    // 2글자 미만
	public static final String WRONG_START  = "WRONG_START";  // 앞 단어의 끝 글자로 시작하지 않음
	public static final String NOT_IN_DICT  = "NOT_IN_DICT";  // 사전에 없는 단어
	public static final String ALREADY_USED = "ALREADY_USED"; // 이미 나온 단어
}
