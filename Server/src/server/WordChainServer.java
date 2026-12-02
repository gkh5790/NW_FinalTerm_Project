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

	// ===== 대기실 · 끝말잇기 진행 상태 =====
	// 아래 변수들(그리고 UserService 의 ready)은 여러 UserService 스레드가 함께 읽고 바꾸므로 반드시 synchronized (chainLock) 안에서만 사용한다.
	// 잠금 순서: chainLock → UserVec → WriteOne. (반대 순서로 잡으면 서로 기다리다 멈출 수 있음)
	private final Object chainLock = new Object(); // 대기실 · 게임 상태 전용 열쇠
	private final ArrayList<UserService> players = new ArrayList<>(); // 참가(/JOIN_OK)한 사람들, 참가한 순서
	private boolean playing = false; // false = 대기실, true = 게임 중
	private String lastWord = null; // 마지막으로 인정된 단어 (null = 아직 첫 단어 전)
	private final HashSet<String> usedWords = new HashSet<>(); // 이미 나온 단어
	private final ArrayList<UserService> turnOrder = new ArrayList<>(); // 이번 게임의 차례 순서
	private int turnIndex = 0; // turnOrder 에서 지금 차례인 사람의 위치

	// ===== 제한 시간 =====
	static int turnSeconds = Protocol.TURN_SECONDS; // 한 차례 제한 시간(초). 테스트에서 줄일 수 있게 static 변수로 둠
	private final Timer turnTimer = new Timer(true); // 제한 시간을 재는 스레드 (데몬: 서버 창을 닫으면 같이 끝남)
	private TimerTask turnTask = null; // 지금 재고 있는 차례의 시간 초과 작업
	private int turnSeq = 0; // 차례가 바뀔 때마다 1 증가. 지난 차례의 타이머가 늦게 실행돼도 무시하기 위함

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

	// 참가 완료 사용자 전원에게 전송
	public void WriteAll(String str) {
		synchronized (UserVec) {
			for (int i = 0; i < UserVec.size(); i++) {
				UserService user = UserVec.get(i);
				if (user.isJoined())
					user.WriteOne(str);
			}
		}
		AppendText("[방송] " + str);
	}

	// ===================== 대기실 (모두 chainLock 안에서 호출) =====================

	// /PLAYER_LIST 닉네임:준비여부,...  예) "/PLAYER_LIST 호랑이:1,고양이:0"  (1 = 준비 완료)
	private String playerListMessage() {
		StringBuilder sb = new StringBuilder();
		for (UserService p : players) {
			if (sb.length() > 0) sb.append(',');
			sb.append(p.UserName).append(':').append(p.ready ? 1 : 0);
		}
		return Protocol.PLAYER_LIST + " " + sb;
	}

	// 2명 이상이 모두 준비했으면 게임 시작
	private void tryStartGame() {
		if (playing || players.size() < Protocol.MIN_PLAYERS) return;
		for (UserService p : players) if (!p.ready) return;

		playing = true;
		turnOrder.clear();
		turnOrder.addAll(players); // 참가한 순서 = 차례 순서
		turnIndex = 0;
		lastWord = null;
		usedWords.clear();
		for (UserService p : turnOrder) p.wordCount = 0; // 단어 수는 게임마다 새로 셈

		StringBuilder order = new StringBuilder();
		for (UserService p : turnOrder) {
			if (order.length() > 0) order.append(',');
			order.append(p.UserName);
		}
		WriteAll(Protocol.GAME_START + " " + order); // /GAME_START 호랑이,고양이
		AppendText("게임 시작 (" + turnOrder.size() + "명)");
		sendTurn(); // 첫 번째 사람 차례 (첫 단어는 아무 단어나)
	}

	// 게임을 끝내고 대기실로 돌아간다. 모두 '준비 안 됨'으로 바뀌므로 새 게임은 다시 /READY 해야 시작
	//  /GAME_OVER 사유 패자 승자,승자,...  예) "/GAME_OVER TIMEOUT 고양이 호랑이,토끼"
	private void endGame(String reason, UserService loser) {
		stopTurnTimer();
		StringBuilder winners = new StringBuilder();
		for (UserService p : turnOrder) {
			if (p == loser) continue; // 패자를 뺀 나머지 전원이 승자
			if (winners.length() > 0) winners.append(',');
			winners.append(p.UserName);
		}
		// 이번 게임에 참여한 사람들의 단어 수  예) "호랑이:3,고양이:2,토끼:2" (/PLAYER_LIST 와 같은 닉네임:값 형식)
		StringBuilder counts = new StringBuilder();
		for (UserService p : turnOrder) {
			if (counts.length() > 0) counts.append(',');
			counts.append(p.UserName).append(':').append(p.wordCount);
		}
		WriteAll(Protocol.GAME_OVER + " " + reason + " " + loser.UserName + " " + winners + " " + counts);
		AppendText("게임 종료: " + reason + " / 패자 " + loser.UserName + ", 승자 " + winners + ", 단어 수 " + counts);
		playing = false;
		turnOrder.clear();
		for (UserService p : players) p.ready = false;
		WriteAll(playerListMessage());
		AppendText("게임 종료 → 대기실로 복귀");
	}

	// ===================== 차례 관리 (모두 chainLock 안에서 호출) =====================

	// /TURN 닉네임 [시작글자...]  예) "/TURN 호랑이" (첫 단어), "/TURN 고양이 력 역"
	private String turnMessage() {
		String msg = Protocol.TURN + " " + turnOrder.get(turnIndex).UserName;
		if (lastWord != null) msg += " " + WordRule.startChars(lastWord);
		return msg;
	}

	// 차례를 알리고 그 사람의 제한 시간을 새로 잰다
	private void sendTurn() {
		WriteAll(turnMessage());
		stopTurnTimer();
		final int seq = turnSeq;
		turnTask = new TimerTask() {
			public void run() {
				synchronized (chainLock) {
					// 그사이 단어가 인정돼 차례가 바뀌었거나 게임이 끝났으면 이 타이머는 무시
					if (!playing || seq != turnSeq) return;
					UserService loser = turnOrder.get(turnIndex);
					AppendText("시간 초과: " + loser.UserName + " (" + turnSeconds + "초)");
					endGame(Protocol.TIMEOUT, loser);
				}
			}
		};
		turnTimer.schedule(turnTask, turnSeconds * 1000L);
	}

	// 지금 재고 있는 제한 시간을 멈춘다 (차례가 바뀌거나 게임이 끝날 때)
	private void stopTurnTimer() {
		turnSeq++;
		if (turnTask != null) turnTask.cancel();
		turnTask = null;
	}

	// 나간 사람을 대기실과 차례에서 뺀다.
	//  - 대기실에서 나감 → 목록 갱신. 남은 사람이 모두 준비 상태면 게임 시작
	//  - 게임 중, 차례인 사람이 나감 → 게임 종료(/GAME_OVER LEFT 나간사람 승자) 후 대기실로
	//  - 게임 중, 차례가 아닌 사람이 나감 → 게임 계속. 단, 남은 사람이 2명 미만이면 종료
	void removePlayer(UserService user) {
		synchronized (chainLock) {
			if (!players.remove(user)) return; // 참가 전에 나간 사람

			if (!playing) {
				WriteAll(playerListMessage());
				tryStartGame();
				return;
			}
			int idx = turnOrder.indexOf(user);
			if (idx < 0) return; // (게임 중에는 새로 참가할 수 없으므로 실제로는 생기지 않음)
			boolean wasHisTurn = (idx == turnIndex);

			// 차례인 사람이 나갔거나, 나간 뒤 남는 사람이 2명 미만이면 게임 종료 (나간 사람이 패자)
			if (wasHisTurn || turnOrder.size() - 1 < Protocol.MIN_PLAYERS) {
				AppendText(user.UserName + " 님이 게임 중에 나갔습니다.");
				endGame(Protocol.LEFT, user); // turnOrder 에서 빼기 전에 불러야 승자를 찾을 수 있음
				return;
			}
			turnOrder.remove(idx);
			if (idx < turnIndex) turnIndex--; // 앞사람이 빠지면 번호가 하나씩 당겨져야 같은 사람을 가리킴
		}
	}

	// 닉네임: 2~10자, 공백 없음
	private static boolean isValidName(String name) {
		if (name == null || name.length() < 2 || name.length() > 10)
			return false;
		for (char ch : name.toCharArray()) {
			if (Character.isWhitespace(ch))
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

		// /JOIN_OK 후에 채워짐. 다른 유저의 스레드(WriteAll 등)도 읽으므로 volatile
		volatile int PlayerId = 0; // 0 = 아직 참가 전
		volatile String UserName = "";
		boolean ready = false; // 대기실 준비 상태 (chainLock 안에서만 읽고 씀)
		int wordCount = 0; // 이번 게임에서 인정받은 단어 수 (chainLock 안에서만 읽고 씀)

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
					WriteAll(Protocol.CHAT + " " + UserName + " " + arg);
				break;
			case Protocol.WORD:
				if (isJoined())
					Word(arg);
				break;
			default:
				// 정의되지 않은 메시지는 무시 (서버 로그에는 위에서 이미 남김)
				break;
			}
			return true;
		}

		// /JOIN 닉네임 : 검사를 통과하면 대기실에 들어가고, 전원에게 /PLAYER_LIST 를 보낸다
		private void Join(String name) {
			String reason = null;
			// 잠금 순서 chainLock → UserVec 를 지킨다.
			// chainLock: 게임 중인지 확인 / UserVec: 같은 이름 두 명이 동시에 들어오는 걸 막음
			synchronized (chainLock) {
				if (playing) {
					reason = Protocol.GAME_IN_PROGRESS; // 게임 중에는 참가 불가
				} else {
					synchronized (UserVec) {
						if (!isValidName(name)) {
							reason = Protocol.INVALID_NAME;
						} else {
							for (int i = 0; i < UserVec.size(); i++) {
								UserService user = UserVec.get(i);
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
				}
				if (reason == null) {
					players.add(this);
					WriteOne(Protocol.JOIN_OK + " " + PlayerId);
					WriteAll(playerListMessage()); // 대기실 목록 갱신
				}
			}
			if (reason != null) {
				WriteOne(Protocol.JOIN_FAIL + " " + reason);
				AppendText("[거절] 참가 " + name + " → " + reason);
				return;
			}
			AppendText(UserName + " 참가 (ID " + PlayerId + ")");
		}

		// /READY : 대기실에서 준비 / 준비 취소. 2명 이상 모두 준비되면 게임 시작
		private void Ready() {
			synchronized (chainLock) {
				if (playing) return; // 게임 중에는 무시
				ready = !ready;
				WriteAll(playerListMessage());
				tryStartGame();
			}
		}

		// 끝말잇기 규칙 검사, 통과하면 전원에게 /WORD_OK + 다음 /TURN, 실패하면 보낸 사람에게만 /WORD_FAIL
		private void Word(String word) {
			String reason = null;
			// 차례 확인 · 규칙 검사 · 상태 갱신 · 차례 넘기기를 한 번에 처리한다.
			// 두 사람이 동시에 보내도 한 명씩 차례대로 처리되므로, 차례가 꼬이거나 단어가 두 갈래로 갈라지지 않는다.
			synchronized (chainLock) {
				if (!playing) {
					reason = Protocol.NOT_PLAYING; // 대기실 상태 (게임 시작 전이거나 이미 끝남)
				} else if (turnOrder.get(turnIndex) != this) {
					reason = Protocol.NOT_YOUR_TURN;
				} else if (word.length() < 2) {
					reason = Protocol.TOO_SHORT;
				} else if (lastWord != null && !WordRule.canFollow(lastWord, word)) { // 두음법칙 포함
					reason = Protocol.WRONG_START;
				} else if (usedWords.contains(word)) { // 이미 나온 단어는 우리말샘에 물어볼 필요 없이 먼저 거절
					reason = Protocol.ALREADY_USED;
				} else {
					// 마지막으로 우리말샘 API 확인 (네트워크를 쓰므로 다른 검사를 모두 통과한 단어만 물어본다)
					WordDictionary.Result result = dictionary.check(word);
					if (result == WordDictionary.Result.ERROR)
						reason = Protocol.DICT_ERROR; // API 에 연결할 수 없음 (차례는 그대로)
					else if (result == WordDictionary.Result.NOT_FOUND)
						reason = Protocol.NOT_IN_DICT;
				}

				if (reason == null) { // 모든 검사 통과
					lastWord = word;
					usedWords.add(word);
					wordCount++; // 이 사람이 인정받은 단어 수
					WriteAll(Protocol.WORD_OK + " " + UserName + " " + word + " " + wordCount); // /WORD_OK 호랑이 노력 1
					turnIndex = (turnIndex + 1) % turnOrder.size(); // 다음 사람에게 차례 넘김 (마지막 다음은 처음)
					sendTurn(); // 다음 사람의 제한 시간을 새로 잼 (거절되면 시간은 그대로 계속 흐름)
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
			removePlayer(this); // 대기실 · 차례에서 빼고, 필요하면 게임 종료
		}

		// 이 클라이언트에게 메시지 전송. 자기 스레드와 다른 유저의 WriteAll 이 동시에 부를 수 있으므로 synchronized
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
