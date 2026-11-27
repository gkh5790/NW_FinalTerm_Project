package server;

public final class Protocol {
	private Protocol() {}

	public static final int PORT = 30000; //
	public static final int MIN_PLAYERS = 2; // 게임 시작에 필요한 최소 인원
	public static final int TURN_SECONDS = 15; // 한 차례 제한 시간(초). /TURN 을 받은 순간부터 잼

	// 클라이언트 - 서버
	public static final String JOIN  = "/JOIN";
	public static final String READY = "/READY"; // 대기실에서 준비 / 준비 취소
	public static final String CHAT  = "/CHAT";
	public static final String WORD  = "/WORD";
	public static final String QUIT  = "/QUIT";

	// 서버 - 클라이언트
	public static final String JOIN_OK     = "/JOIN_OK";
	public static final String JOIN_FAIL   = "/JOIN_FAIL";
	public static final String PLAYER_LIST = "/PLAYER_LIST"; // /PLAYER_LIST 닉네임:준비여부,...
	public static final String GAME_START  = "/GAME_START";  // /GAME_START 닉네임,닉네임,... (차례 순서)
	public static final String WORD_OK     = "/WORD_OK"; // /WORD_OK 닉네임 단어 그사람의단어수
	public static final String WORD_FAIL   = "/WORD_FAIL";
	public static final String TURN        = "/TURN"; // /TURN 닉네임
	public static final String GAME_OVER   = "/GAME_OVER"; // /GAME_OVER 사유 패자 승자,... 닉네임:단어수,... (패자를 뺀 나머지 전원이 승자)

	// GAME_OVER 사유
	public static final String LEFT    = "LEFT";    // 패자가 게임 중에 나감
	public static final String TIMEOUT = "TIMEOUT"; // 패자가 제한 시간 안에 단어를 내지 못함

	// JOIN_FAIL
	public static final String INVALID_NAME     = "INVALID_NAME";
	public static final String DUPLICATE_NAME   = "DUPLICATE_NAME";
	public static final String GAME_IN_PROGRESS = "GAME_IN_PROGRESS"; // 게임 중이라 참가 불가
	// WORD_FAIL 순서대로 검사
	public static final String NOT_PLAYING   = "NOT_PLAYING";   // 게임 중이 아님 (대기실)
	public static final String NOT_YOUR_TURN = "NOT_YOUR_TURN"; // 내 차례가 아님
	public static final String TOO_SHORT    = "TOO_SHORT";    // 2글자 미만
	public static final String WRONG_START  = "WRONG_START";  // 앞 단어의 끝 글자(두음법칙 포함)로 시작하지 않음
	public static final String ALREADY_USED = "ALREADY_USED"; // 이미 나온 단어
	public static final String DICT_ERROR   = "DICT_ERROR";   // 우리말샘 사전 API 에 연결할 수 없음
	public static final String NOT_IN_DICT  = "NOT_IN_DICT";  // 우리말샘 사전에 없는 단어
}
