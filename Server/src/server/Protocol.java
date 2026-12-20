package server;

public final class Protocol {
	private Protocol() {}

	public static final int PORT = 30000; // 서버 포트 번호
	public static final int MIN_PLAYERS = 2; // 게임 시작에 필요한 최소 인원

	// 난이도와 한 차례 제한 시간(초). /TURN 을 받은 순간부터 잼
	public static final String EASY   = "EASY";
	public static final String NORMAL = "NORMAL";
	public static final String HARD   = "HARD";
	public static final int EASY_SECONDS   = 20;
	public static final int NORMAL_SECONDS = 15;
	public static final int HARD_SECONDS   = 10;

	public static final int SCORE_PER_CHAR = 10;  // 인정된 단어의 한 글자당 점수
	public static final int TIMEOUT_PENALTY = 30; // 시간 초과한 사람에게서 깎는 점수

	// 클라이언트 - 서버
	public static final String JOIN  = "/JOIN";
	public static final String READY = "/READY"; // 방에서 준비 / 준비 취소 (방장은 필요 없음)
	public static final String CHAT  = "/CHAT";
	public static final String WORD  = "/WORD";
	public static final String QUIT  = "/QUIT";
	public static final String ROOM_CREATE = "/ROOM_CREATE"; // /ROOM_CREATE 난이도 방이름
	public static final String ROOM_JOIN   = "/ROOM_JOIN";   // /ROOM_JOIN 방번호
	public static final String ROOM_LEAVE  = "/ROOM_LEAVE";  // 방에서 나와 로비로
	// 방장 전용
	public static final String START = "/START"; // 게임 시작
	public static final String LEVEL = "/LEVEL"; // /LEVEL 난이도
	public static final String KICK  = "/KICK";  // /KICK 닉네임

	// 서버 - 클라이언트
	public static final String JOIN_OK     = "/JOIN_OK";
	public static final String JOIN_FAIL   = "/JOIN_FAIL";
	public static final String ROOM_LIST   = "/ROOM_LIST"; // /ROOM_LIST 번호:난이도:상태:인원:방이름,... (로비에 있는 사람에게)
	public static final String ROOM_INFO   = "/ROOM_INFO"; // /ROOM_INFO 번호 방장 난이도 제한시간 방이름 (입장 승인, 방 정보 변경)
	public static final String ROOM_FAIL   = "/ROOM_FAIL"; // /ROOM_FAIL 사유
	public static final String KICKED      = "/KICKED";    // 강퇴당함
	public static final String PLAYER_LIST = "/PLAYER_LIST"; // /PLAYER_LIST 닉네임:준비여부,...
	public static final String GAME_START  = "/GAME_START";  // /GAME_START 닉네임,닉네임,... (차례 순서)
	public static final String WORD_OK     = "/WORD_OK"; // /WORD_OK 닉네임 단어 그사람의단어수
	public static final String WORD_FAIL   = "/WORD_FAIL";
	public static final String SCORE       = "/SCORE"; // /SCORE 닉네임:점수,... (점수가 바뀔 때마다 게임 참가자 전체, 음수 가능)
	public static final String TURN        = "/TURN"; // /TURN 닉네임
	public static final String GAME_OVER   = "/GAME_OVER"; // /GAME_OVER 사유 끝낸사람 승자,... 닉네임:단어수,... (승자 = 점수 1등)

	// GAME_OVER 사유
	public static final String LEFT    = "LEFT";    // 게임 중에 나감 (나간 사람은 승자가 될 수 없음)
	public static final String TIMEOUT = "TIMEOUT"; // 제한 시간 안에 단어를 내지 못함 (감점)

	// JOIN_FAIL
	public static final String INVALID_NAME     = "INVALID_NAME";
	public static final String DUPLICATE_NAME   = "DUPLICATE_NAME";
	// ROOM_FAIL
	public static final String GAME_IN_PROGRESS = "GAME_IN_PROGRESS"; // 그 방이 게임 중
	public static final String NO_ROOM          = "NO_ROOM";          // 없는 방
	public static final String ALREADY_IN_ROOM  = "ALREADY_IN_ROOM";  // 이미 방에 들어가 있음
	public static final String NOT_IN_ROOM      = "NOT_IN_ROOM";      // 방에 들어가 있지 않음
	public static final String INVALID_TITLE    = "INVALID_TITLE";    // 방 이름 형식 오류
	public static final String INVALID_LEVEL    = "INVALID_LEVEL";    // 없는 난이도
	public static final String NOT_HOST         = "NOT_HOST";         // 방장만 할 수 있음
	public static final String NOT_ENOUGH       = "NOT_ENOUGH";       // 2명 미만이라 시작 불가
	public static final String NOT_READY        = "NOT_READY";        // 준비하지 않은 사람이 있어 시작 불가
	public static final String NO_PLAYER        = "NO_PLAYER";        // 강퇴할 사람이 방에 없음
	// WORD_FAIL 순서대로 검사
	public static final String NOT_PLAYING   = "NOT_PLAYING";   // 게임 중이 아님 (로비, 방에서 대기 중)
	public static final String NOT_YOUR_TURN = "NOT_YOUR_TURN"; // 내 차례가 아님
	public static final String TOO_SHORT    = "TOO_SHORT";    // 2글자 미만
	public static final String WRONG_START  = "WRONG_START";  // 앞 단어의 끝 글자(두음법칙 포함)로 시작하지 않음
	public static final String ALREADY_USED = "ALREADY_USED"; // 이미 나온 단어
	public static final String DICT_ERROR   = "DICT_ERROR";   // 우리말샘 사전 API 에 연결할 수 없음
	public static final String NOT_IN_DICT  = "NOT_IN_DICT";  // 우리말샘 사전에 없는 단어
}
