package server;

import java.awt.EventQueue;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Timer;
import java.util.TimerTask;
import java.util.TreeMap;
import java.util.Vector;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

public class WordChainServer extends JFrame {

	private static final long serialVersionUID = 1L;
	private JPanel contentPane;
	JTextArea textArea;
	private JButton btnServerStart;

	private ServerSocket socket; // 서버소켓
	private Vector<UserService> UserVec = new Vector<>(); // 연결된 사용자
	private int nextPlayerId = 1; // 참가자에게 번호 부여
	private WordDictionary dictionary = new WordDictionary(); // 단어 사전에 등록된 단어만 인정.

	// ===== 게임방 =====
	// 방 목록과 각 방의 상태(그리고 UserService 의 room, ready, score 등)는 여러 스레드가 함께 읽고 바꾸므로
	// 반드시 synchronized (chainLock) 안에서만 사용한다.
	// 잠금 순서: chainLock → UserVec → WriteOne. (반대 순서로 잡으면 서로 기다리다 멈출 수 있음)
	private final Object chainLock = new Object();
	private final TreeMap<Integer, Room> rooms = new TreeMap<>(); // 방 번호 → 방 (번호 순서로 정렬)
	private int nextRoomId = 1;

	private final Timer turnTimer = new Timer(true); // 모든 방의 제한 시간을 재는 스레드 (데몬: 서버 창을 닫으면 같이 끝남)
	static long millisPerSecond = 1000L; // 테스트에서 시간을 빠르게 하려고 static 변수로 둠

	public static void main(String[] args) {
		EventQueue.invokeLater(new Runnable() {
			public void run() {
				try {
					WordChainServer frame = new WordChainServer();
					frame.setVisible(true);
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		});
	}

	public WordChainServer() {
		setTitle("끝말잇기 서버");
		setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
		setBounds(100, 100, 338, 386);
		contentPane = new JPanel();
		contentPane.setBorder(new EmptyBorder(5, 5, 5, 5));
		setContentPane(contentPane);
		contentPane.setLayout(null);

		JScrollPane scrollPane = new JScrollPane();
		scrollPane.setBounds(12, 10, 300, 280);
		contentPane.add(scrollPane);

		textArea = new JTextArea();
		textArea.setEditable(false);
		scrollPane.setViewportView(textArea);

		btnServerStart = new JButton("Server Start");
		btnServerStart.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				startServer(Protocol.PORT); // 포트는 Protocol.PORT(30000) 고정
			}
		});
		btnServerStart.setBounds(12, 300, 300, 35);
		contentPane.add(btnServerStart);
	}

	/** Server Start 버튼: 사전 로드 → 서버소켓 생성 → AcceptServer 스레드 시작 */
	void startServer(int port) {
		loadDictionary(); // 클라이언트를 받기 전에 사전을 먼저 다 읽어 둔다
		try {
			socket = new ServerSocket(port);
		} catch (IOException e1) {
			AppendText("서버 시작 실패: " + e1.getMessage());
			return;
		}
		AppendText("WordChain Server Running.. (port " + port + ")");
		btnServerStart.setText("WordChain Server Running..");
		btnServerStart.setEnabled(false); // 서버를 더이상 실행시키지 못 하게 막음
		AcceptServer accept_server = new AcceptServer();
		accept_server.start();
	}

	// 우리말샘 Open API 인증키 읽기 (프로젝트 폴더의 apikey.txt, GitHub 에는 올리지 않음)
	private void loadDictionary() {
		dictionary.setLogger(this::AppendText); // 사전 API 결과를 서버 로그 창에 표시
		if (dictionary.loadApiKey("apikey.txt") || dictionary.loadApiKey("../apikey.txt")) // 저장소 최상위 폴더
			AppendText("우리말샘 사전 API 사용 준비 완료");
		else
			AppendText("!! apikey.txt 가 없습니다. 단어를 확인할 수 없어 모든 /WORD 가 DICT_ERROR 로 거절됩니다.");
	}

	// 새로운 참가자 accept() 하고 유저 스레드를 새로 생성.
	class AcceptServer extends Thread {
		public void run() {
			while (true) { // 사용자 접속을 계속해서 받기 위해 while문 사용
				try {
					AppendText("Waiting clients ...");
					Socket client_socket = socket.accept(); // accept가 일어나기 전까지는 무한 대기중
					AppendText("새로운 연결 from " + client_socket.getRemoteSocketAddress());
					UserService new_user = new UserService(client_socket); // User 당 하나씩 Thread 생성
					UserVec.add(new_user);
					AppendText("현재 연결 수 " + UserVec.size());
					new_user.start(); // 만든 객체의 스레드 실행
				} catch (IOException e) {
					AppendText("----- accept 에러 발생 -----");
				}
			}
		}
	}

	public void AppendText(String str) {
		SwingUtilities.invokeLater(() -> {
			textArea.append(str + "\n");
			textArea.setCaretPosition(textArea.getText().length());
		});
	}

	// 방에 들어가지 않은(로비에 있는) 참가자에게 전송
	private void WriteLobby(String str) {
		synchronized (UserVec) {
			for (UserService user : UserVec)
				if (user.isJoined() && user.room == null) user.WriteOne(str);
		}
		AppendText("[로비] " + str);
	}

	// ===================== 로비 (chainLock 안에서 호출) =====================

	// /ROOM_LIST 번호:난이도:상태:인원:방이름,...  예) "/ROOM_LIST 1:NORMAL:WAIT:2:초보만,2:HARD:PLAY:3:고수방"  (방이 없으면 "/ROOM_LIST")
	private String roomListMessage() {
		StringBuilder sb = new StringBuilder();
		for (Room r : rooms.values()) {
			sb.append(sb.length() > 0 ? "," : " ");
			sb.append(r.id).append(':').append(r.level).append(':').append(r.playing ? "PLAY" : "WAIT")
				.append(':').append(r.players.size()).append(':').append(r.title);
		}
		return Protocol.ROOM_LIST + sb;
	}

	// 난이도별 한 차례 제한 시간(초). 없는 난이도면 0
	private static int secondsOf(String level) {
		switch (level) {
		case Protocol.EASY:   return Protocol.EASY_SECONDS;
		case Protocol.NORMAL: return Protocol.NORMAL_SECONDS;
		case Protocol.HARD:   return Protocol.HARD_SECONDS;
		default: return 0;
		}
	}

	// 방 이름: 1~20자. 쉼표와 콜론은 /ROOM_LIST 의 구분 기호라 쓸 수 없음
	private static boolean isValidTitle(String title) {
		return !title.isEmpty() && title.length() <= 20 && title.indexOf(',') < 0 && title.indexOf(':') < 0;
	}

	// 게임방 하나. 방마다 참가자, 방장, 난이도, 게임 상태, 타이머를 따로 가진다.
	// 모든 변수와 메서드는 synchronized (chainLock) 안에서만 사용한다.
	private class Room {
		final int id;
		final String title;
		String level; // EASY, NORMAL, HARD
		UserService host; // 방장. 방장이 나가면 가장 먼저 들어온 사람이 이어받음
		final ArrayList<UserService> players = new ArrayList<>(); // 들어온 순서

		boolean playing = false; // false = 대기 중, true = 게임 중
		String lastWord = null; // 마지막으로 인정된 단어 (null = 아직 첫 단어 전)
		final HashSet<String> usedWords = new HashSet<>(); // 이미 나온 단어
		final ArrayList<UserService> turnOrder = new ArrayList<>(); // 이번 게임의 차례 순서
		int turnIndex = 0; // turnOrder 에서 지금 차례인 사람의 위치

		TimerTask turnTask = null; // 지금 재고 있는 차례의 시간 초과 작업
		int turnSeq = 0; // 차례가 바뀔 때마다 1 증가. 지난 차례의 타이머가 늦게 실행돼도 무시하기 위함
		boolean checking = false; // 지금 차례인 사람의 단어를 사전에서 확인하는 중
		boolean timedOut = false; // 사전 확인 중에 제한 시간이 지남 (확인 결과가 나온 뒤에 판정)

		Room(int id, String title, String level) {
			this.id = id;
			this.title = title;
			this.level = level;
		}

		// 이 방에 있는 사람 모두에게 전송
		void write(String str) {
			for (UserService p : players) p.WriteOne(str);
			AppendText("[" + id + "번 방] " + str);
		}

		// /ROOM_INFO 번호 방장 난이도 제한시간 방이름  예) "/ROOM_INFO 1 호랑이 NORMAL 15 초보만 오세요"
		String infoMessage() {
			return Protocol.ROOM_INFO + " " + id + " " + host.UserName + " " + level + " " + secondsOf(level) + " " + title;
		}

		// /PLAYER_LIST 닉네임:준비여부,...  (1 = 준비 완료. 방장은 준비 없이 시작 버튼을 누르므로 항상 1)
		String playerListMessage() {
			StringBuilder sb = new StringBuilder();
			for (UserService p : players) {
				if (sb.length() > 0) sb.append(',');
				sb.append(p.UserName).append(':').append(p == host || p.ready ? 1 : 0);
			}
			return Protocol.PLAYER_LIST + " " + sb;
		}

		void enter(UserService user) {
			if (host == null) host = user; // 방을 만든 사람
			user.ready = false;
			user.room = this;
			players.add(user);
			user.WriteOne(infoMessage()); // 입장 승인
			write(playerListMessage());
			WriteLobby(roomListMessage());
		}

		// 방에서 뺀다 (나가기, 강퇴, 연결 끊김).
		//  - 마지막 사람이 나감 → 방 삭제
		//  - 방장이 나감 → 가장 먼저 들어온 사람이 새 방장
		//  - 게임 중, 차례인 사람이 나가거나 남은 사람이 2명 미만 → 게임 종료 / 그 밖에는 게임 계속
		void leave(UserService user) {
			players.remove(user);
			user.room = null;
			if (players.isEmpty()) {
				stopTurnTimer();
				playing = false;
				rooms.remove(id);
				AppendText(id + "번 방 삭제");
			} else {
				if (user == host) {
					host = players.get(0);
					write(infoMessage()); // 새 방장을 알림
				}
				int idx = playing ? turnOrder.indexOf(user) : -1;
				if (idx >= 0 && (idx == turnIndex || turnOrder.size() - 1 < Protocol.MIN_PLAYERS)) {
					endGame(Protocol.LEFT, user); // turnOrder 에서 빼기 전에 불러야 나간 사람의 기록도 결과에 들어감
				} else {
					if (idx >= 0) {
						turnOrder.remove(idx);
						if (idx < turnIndex) turnIndex--; // 앞사람이 빠지면 번호가 하나씩 당겨져야 같은 사람을 가리킴
					}
					write(playerListMessage());
				}
			}
			WriteLobby(roomListMessage());
		}

		// 게임을 시작할 수 없는 이유. 시작할 수 있으면 null
		String whyCannotStart() {
			if (players.size() < Protocol.MIN_PLAYERS) return Protocol.NOT_ENOUGH;
			for (UserService p : players) if (p != host && !p.ready) return Protocol.NOT_READY;
			return null;
		}

		void startGame() {
			playing = true;
			turnOrder.clear();
			turnOrder.addAll(players); // 들어온 순서 = 차례 순서
			turnIndex = 0;
			lastWord = null;
			usedWords.clear();
			StringBuilder order = new StringBuilder();
			for (UserService p : turnOrder) {
				p.wordCount = 0; // 단어 수와 점수는 게임마다 새로 셈
				p.score = 0;
				if (order.length() > 0) order.append(',');
				order.append(p.UserName);
			}
			write(Protocol.GAME_START + " " + order); // /GAME_START 호랑이,고양이
			WriteLobby(roomListMessage());
			sendTurn(); // 첫 번째 사람 차례 (첫 단어는 아무 단어나)
		}

		// 게임을 끝내고 방의 대기 상태로 돌아간다. 모두 '준비 안 됨'으로 바뀜
		//  시간 초과면 그 사람의 점수를 깎은 뒤, 점수가 가장 높은 사람이 승자가 된다.
		//  /GAME_OVER 사유 끝낸사람 승자,... 닉네임:단어수,...  예) "/GAME_OVER TIMEOUT 고양이 호랑이 호랑이:2,고양이:1"
		void endGame(String reason, UserService ender) {
			stopTurnTimer();
			if (reason.equals(Protocol.TIMEOUT)) ender.score -= Protocol.TIMEOUT_PENALTY;
			write(scoreMessage()); // 최종 점수. 결과 화면에서 쓸 수 있게 /GAME_OVER 보다 먼저 보냄
			String winners = findWinners(reason.equals(Protocol.LEFT) ? ender : null); // 나간 사람은 승자가 될 수 없음
			StringBuilder counts = new StringBuilder();
			for (UserService p : turnOrder) {
				if (counts.length() > 0) counts.append(',');
				counts.append(p.UserName).append(':').append(p.wordCount);
			}
			write(Protocol.GAME_OVER + " " + reason + " " + ender.UserName + " " + winners + " " + counts);
			playing = false;
			turnOrder.clear();
			for (UserService p : players) p.ready = false;
			write(playerListMessage());
			WriteLobby(roomListMessage());
		}

		// 점수 1등. 동점이면 단어 수가 많은 사람, 그것도 같으면 공동 승리 (쉼표로 이어 보냄)
		String findWinners(UserService excluded) {
			ArrayList<UserService> best = new ArrayList<>();
			for (UserService p : turnOrder) {
				if (p == excluded) continue;
				if (!best.isEmpty()) {
					UserService b = best.get(0);
					int diff = p.score != b.score ? p.score - b.score : p.wordCount - b.wordCount;
					if (diff < 0) continue; // 지금까지의 1등보다 낮음
					if (diff > 0) best.clear(); // 새로운 1등
				}
				best.add(p);
			}
			StringBuilder sb = new StringBuilder();
			for (UserService p : best) {
				if (sb.length() > 0) sb.append(',');
				sb.append(p.UserName);
			}
			return sb.toString();
		}

		// /SCORE 닉네임:점수,...  예) "/SCORE 호랑이:50,고양이:20"  (/PLAYER_LIST 와 같은 형식)
		String scoreMessage() {
			StringBuilder sb = new StringBuilder();
			for (UserService p : turnOrder) {
				if (sb.length() > 0) sb.append(',');
				sb.append(p.UserName).append(':').append(p.score);
			}
			return Protocol.SCORE + " " + sb;
		}

		// 단어가 모든 검사를 통과했을 때: 점수를 더하고 다음 사람에게 차례를 넘긴다
		void acceptWord(UserService user, String word) {
			lastWord = word;
			usedWords.add(word);
			user.wordCount++; // 이 사람이 인정받은 단어 수
			user.score += word.length() * Protocol.SCORE_PER_CHAR; // 긴 단어일수록 높은 점수
			write(Protocol.WORD_OK + " " + user.UserName + " " + word + " " + user.wordCount); // /WORD_OK 호랑이 노력 1
			write(scoreMessage());
			turnIndex = (turnIndex + 1) % turnOrder.size(); // 마지막 다음은 처음
			sendTurn();
		}

		// 차례를 알리고 그 사람의 제한 시간을 새로 잰다.
		//  /TURN 닉네임 [시작글자...]  예) "/TURN 호랑이" (첫 단어), "/TURN 고양이 력 역"
		void sendTurn() {
			write(Protocol.TURN + " " + turnOrder.get(turnIndex).UserName
				+ (lastWord != null ? " " + WordRule.startChars(lastWord) : ""));
			stopTurnTimer();
			final int seq = turnSeq;
			turnTask = new TimerTask() {
				public void run() {
					synchronized (chainLock) {
						// 그사이 차례가 바뀌었거나 게임이 끝났으면 이 타이머는 무시
						if (!playing || seq != turnSeq) return;
						if (checking) timedOut = true; // 시간 안에 낸 단어를 확인하는 중이면 결과를 기다림
						else timeout();
					}
				}
			};
			turnTimer.schedule(turnTask, secondsOf(level) * millisPerSecond);
		}

		void timeout() {
			UserService late = turnOrder.get(turnIndex);
			AppendText("시간 초과: " + late.UserName + " (" + Protocol.TIMEOUT_PENALTY + "점 감점)");
			endGame(Protocol.TIMEOUT, late);
		}

		// 지금 재고 있는 제한 시간을 멈춘다 (차례가 바뀌거나 게임이 끝날 때)
		void stopTurnTimer() {
			turnSeq++;
			checking = timedOut = false;
			if (turnTask != null) turnTask.cancel();
			turnTask = null;
		}
	}

	// 닉네임: 2~10자, 공백 없음. 쉼표와 콜론은 목록의 구분 기호라 쓸 수 없음
	private static boolean isValidName(String name) {
		if (name == null || name.length() < 2 || name.length() > 10)
			return false;
		for (char ch : name.toCharArray()) {
			if (Character.isWhitespace(ch) || ch == ',' || ch == ':')
				return false;
		}
		return true;
	}

	// User 당 생성되는 Thread. 특정 유저 한 명과 메시지를 주고 받는다
	class UserService extends Thread {
		private InputStream is;
		private OutputStream os;
		private DataInputStream dis;
		private DataOutputStream dos;
		private Socket client_socket;

		// /JOIN_OK 후에 채워짐. 다른 유저의 스레드(WriteLobby 등)도 읽으므로 volatile
		volatile int PlayerId = 0; // 0 = 아직 참가 전
		volatile String UserName = "";
		Room room = null; // 들어가 있는 방. null = 로비 (chainLock 안에서만 읽고 씀)
		boolean ready = false; // 방에서의 준비 상태 (chainLock 안에서만 읽고 씀)
		int wordCount = 0; // 이번 게임에서 인정받은 단어 수 (chainLock 안에서만 읽고 씀)
		int score = 0; // 이번 게임의 점수. 시간 초과로 깎이면 음수가 될 수 있음 (chainLock 안에서만 읽고 씀)

		public UserService(Socket client_socket) throws IOException {

			this.client_socket = client_socket;
			is = client_socket.getInputStream();
			dis = new DataInputStream(is);
			os = client_socket.getOutputStream();
			dos = new DataOutputStream(os);
		}

		boolean isJoined() {
			return PlayerId != 0;
		}

		private String who() {
			return isJoined() ? UserName : String.valueOf(client_socket.getRemoteSocketAddress());
		}

		public void run() {
			try {
				while (true) {
					String msg = dis.readUTF().trim(); // 클라이언트가 연결을 끊으면 EOFException 발생
					AppendText("[" + who() + "] " + msg);
					if (!handle(msg))
						break; // /QUIT
				}
			} catch (IOException e) {
				AppendText("[" + who() + "] 연결 끊김");
			} finally {
				logout();
			}
		}

		// 명령 하나 처리. 연결을 끊어야 하면 false
		private boolean handle(String msg) {
			String[] args = msg.split(" ", 2); // [명령어, 나머지 전부] - 채팅처럼 공백이 들어간 인자도 통째로 받기 위해 2로 제한
			String cmd = args[0];
			String arg = args.length > 1 ? args[1].trim() : "";

			switch (cmd) {
			case Protocol.QUIT:
				return false;
			case Protocol.JOIN:
				if (!isJoined())
					Join(arg); // 이미 참가했으면 무시
				break;
			case Protocol.READY:
				if (isJoined())
					Ready();
				break;
			case Protocol.CHAT:
				if (isJoined() && !arg.isEmpty())
					Chat(arg);
				break;
			case Protocol.WORD:
				if (isJoined())
					Word(arg);
				break;
			case Protocol.ROOM_CREATE:
			case Protocol.ROOM_JOIN:
			case Protocol.ROOM_LEAVE:
			case Protocol.START:
			case Protocol.LEVEL:
			case Protocol.KICK:
				if (isJoined())
					RoomCommand(cmd, arg);
				break;
			default:
				// 정의되지 않은 메시지는 무시 (서버 로그에는 위에서 이미 남김)
				break;
			}
			return true;
		}

		// /JOIN 닉네임 : 검사를 통과하면 로비에 들어가고 방 목록을 받는다
		private void Join(String name) {
			String reason = null;
			// 잠금 순서 chainLock → UserVec 를 지킨다. UserVec: 같은 이름 두 명이 동시에 들어오는 걸 막음
			synchronized (chainLock) {
				synchronized (UserVec) {
					if (!isValidName(name)) {
						reason = Protocol.INVALID_NAME;
					} else {
						for (UserService user : UserVec) {
							if (user.isJoined() && user.UserName.equals(name)) {
								reason = Protocol.DUPLICATE_NAME;
								break;
							}
						}
					}
					if (reason == null) {
						UserName = name;
						PlayerId = nextPlayerId++;
					}
				}
				if (reason == null) {
					WriteOne(Protocol.JOIN_OK + " " + PlayerId);
					WriteOne(roomListMessage());
				}
			}
			if (reason != null) {
				WriteOne(Protocol.JOIN_FAIL + " " + reason);
				AppendText("[거절] 참가 " + name + " → " + reason);
				return;
			}
			AppendText(UserName + " 참가 (ID " + PlayerId + ")");
		}

		// 방 관련 명령. 할 수 없으면 보낸 사람에게만 /ROOM_FAIL 사유
		private void RoomCommand(String cmd, String arg) {
			String reason;
			synchronized (chainLock) {
				switch (cmd) {
				case Protocol.ROOM_CREATE: reason = createRoom(arg); break;
				case Protocol.ROOM_JOIN:   reason = joinRoom(arg); break;
				case Protocol.ROOM_LEAVE:
					reason = room == null ? Protocol.NOT_IN_ROOM : null;
					if (reason == null) room.leave(this); // 로비 전원(방금 나온 사람 포함)에게 방 목록이 감
					break;
				default: reason = hostCommand(cmd, arg); break;
				}
			}
			if (reason != null) {
				WriteOne(Protocol.ROOM_FAIL + " " + reason);
				AppendText("[거절] " + UserName + " " + cmd + " → " + reason);
			}
		}

		// /ROOM_CREATE 난이도 방이름 : 만든 사람이 방장이 된다
		private String createRoom(String arg) {
			if (room != null) return Protocol.ALREADY_IN_ROOM;
			String[] a = arg.split(" ", 2); // 방 이름에는 공백이 들어갈 수 있음
			String title = a.length > 1 ? a[1].trim() : "";
			if (secondsOf(a[0]) == 0) return Protocol.INVALID_LEVEL;
			if (!isValidTitle(title)) return Protocol.INVALID_TITLE;
			Room r = new Room(nextRoomId++, title, a[0]);
			rooms.put(r.id, r);
			r.enter(this);
			return null;
		}

		// /ROOM_JOIN 번호
		private String joinRoom(String arg) {
			if (room != null) return Protocol.ALREADY_IN_ROOM;
			Room r = null;
			try {
				r = rooms.get(Integer.parseInt(arg));
			} catch (NumberFormatException e) { // 번호가 아니면 없는 방으로 처리
			}
			if (r == null) return Protocol.NO_ROOM;
			if (r.playing) return Protocol.GAME_IN_PROGRESS;
			r.enter(this);
			return null;
		}

		// 방장만 쓸 수 있는 명령: /START, /LEVEL 난이도, /KICK 닉네임 (모두 게임 중에는 불가)
		private String hostCommand(String cmd, String arg) {
			if (room == null) return Protocol.NOT_IN_ROOM;
			if (room.host != this) return Protocol.NOT_HOST;
			if (room.playing) return Protocol.GAME_IN_PROGRESS;
			switch (cmd) {
			case Protocol.START:
				String why = room.whyCannotStart();
				if (why == null) room.startGame();
				return why;
			case Protocol.LEVEL:
				if (secondsOf(arg) == 0) return Protocol.INVALID_LEVEL;
				room.level = arg;
				room.write(room.infoMessage());
				WriteLobby(roomListMessage());
				return null;
			default: // KICK
				for (UserService p : room.players) {
					if (p != this && p.UserName.equals(arg)) {
						p.WriteOne(Protocol.KICKED);
						room.leave(p);
						return null;
					}
				}
				return Protocol.NO_PLAYER;
			}
		}

		// /READY : 방에서 준비 / 준비 취소. 방장은 준비가 필요 없음
		private void Ready() {
			synchronized (chainLock) {
				if (room == null || room.playing || room.host == this) return;
				ready = !ready;
				room.write(room.playerListMessage());
			}
		}

		// /CHAT : 방 안에 있으면 그 방에만, 로비에 있으면 로비에만 보인다
		private void Chat(String text) {
			synchronized (chainLock) {
				String msg = Protocol.CHAT + " " + UserName + " " + text;
				if (room != null) room.write(msg);
				else WriteLobby(msg);
			}
		}

		// 끝말잇기 규칙 검사, 통과하면 방 전원에게 /WORD_OK + /SCORE + 다음 /TURN, 실패하면 보낸 사람에게만 /WORD_FAIL
		private void Word(String word) {
			String reason = null;
			Room r;
			int seq = 0;
			synchronized (chainLock) {
				r = room;
				if (r == null || !r.playing) {
					reason = Protocol.NOT_PLAYING; // 로비이거나 방에서 대기 중
				} else if (r.turnOrder.get(r.turnIndex) != this) {
					reason = Protocol.NOT_YOUR_TURN;
				} else if (word.length() < 2) {
					reason = Protocol.TOO_SHORT;
				} else if (r.lastWord != null && !WordRule.canFollow(r.lastWord, word)) { // 두음법칙 포함
					reason = Protocol.WRONG_START;
				} else if (r.usedWords.contains(word)) {
					reason = Protocol.ALREADY_USED;
				} else {
					r.checking = true;
					seq = r.turnSeq;
				}
			}

			if (reason == null) {
				// 우리말샘 API 확인은 최대 3초가 걸리므로 잠금 밖에서 한다. (안에서 하면 그동안 다른 방까지 모두 멈춤)
				WordDictionary.Result result = dictionary.check(word);
				synchronized (chainLock) {
					if (!r.playing || r.turnSeq != seq) {
						reason = Protocol.NOT_PLAYING; // 확인하는 동안 다른 사람이 나가서 게임이 끝남
					} else if (result == WordDictionary.Result.FOUND) {
						r.acceptWord(this, word);
					} else {
						reason = result == WordDictionary.Result.ERROR ? Protocol.DICT_ERROR : Protocol.NOT_IN_DICT;
						r.checking = false;
						if (r.timedOut) { // 확인하는 동안 제한 시간이 지났음
							WriteOne(Protocol.WORD_FAIL + " " + reason);
							AppendText("[거절] " + UserName + " " + word + " → " + reason);
							r.timeout();
							return;
						}
					}
				}
			}

			if (reason != null) {
				WriteOne(Protocol.WORD_FAIL + " " + reason);
				AppendText("[거절] " + UserName + " " + word + " → " + reason);
			}
		}

		public void logout() {
			if (!UserVec.remove(this))
				return; // 이미 처리됨
			try {
				client_socket.close();
			} catch (IOException e) {
			}
			AppendText("사용자 퇴장: " + who() + ". 현재 연결 수 " + UserVec.size());
			synchronized (chainLock) {
				if (room != null) room.leave(this); // 방 · 차례에서 빼고, 필요하면 게임 종료
			}
		}

		// 이 클라이언트에게 메시지 전송. 자기 스레드와 다른 유저의 스레드가 동시에 부를 수 있으므로 synchronized
		public synchronized void WriteOne(String msg) {
			try {
				dos.writeUTF(msg);
			} catch (IOException e) {
				AppendText("[" + who() + "] dos.write() error");
				try {
					client_socket.close(); // run()의 readUTF()가 예외로 깨어나 logout() 처리
				} catch (IOException e1) {
				}
			}
		}
	}
}
