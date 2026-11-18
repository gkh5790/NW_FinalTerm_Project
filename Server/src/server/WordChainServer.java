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

	// ===== 끝말잇기 진행 상태 =====
	// 아래 변수들은 여러 UserService 스레드가 함께 읽고 바꾸므로 반드시 synchronized (chainLock) 안에서만 사용한다.
	// 잠금 순서: chainLock → UserVec → WriteOne. (반대 순서로 잡으면 서로 기다리다 멈출 수 있음)
	private final Object chainLock = new Object(); // 끝말잇기 상태 전용 열쇠
	private String lastWord = null; // 마지막으로 인정된 단어 (null = 아직 첫 단어 전)
	private final HashSet<String> usedWords = new HashSet<>(); // 이미 나온 단어
	private final ArrayList<UserService> turnOrder = new ArrayList<>(); // 차례 순서 (참가한 순서)
	private int turnIndex = 0; // turnOrder 에서 지금 차례인 사람의 위치
	private String gameOverMessage = null; // 게임이 끝났으면 보낸 /GAME_OVER 메시지, 진행 중이면 null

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

	private void loadDictionary() {
		try {
			int count = dictionary.load("words.txt");
			AppendText("단어 사전 로드 완료: " + count + "개");
		} catch (IOException e) {
			AppendText("단어 사전 로드 실패: " + e.getMessage() + " (프로젝트 폴더에 words.txt가 있는지 확인)");
		}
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

	// ===================== 차례 관리 (모두 chainLock 안에서 호출) =====================

	// /TURN 닉네임 [시작글자...]  예) "/TURN 호랑이" (첫 단어), "/TURN 고양이 력 역"
	private String turnMessage() {
		String msg = Protocol.TURN + " " + turnOrder.get(turnIndex).UserName;
		if (lastWord != null) msg += " " + WordRule.startChars(lastWord);
		return msg;
	}

	// 참가 완료된 사람을 차례 맨 뒤에 넣고, 지금 누구 차례인지 전원에게 알린다
	void addToTurnOrder(UserService user) {
		synchronized (chainLock) {
			turnOrder.add(user);
			if (gameOverMessage != null) user.WriteOne(gameOverMessage); // 이미 끝난 게임이면 종료 사실만 알려줌
			else WriteAll(turnMessage());
		}
	}

	// 나간 사람을 차례에서 뺀다.
	//  - 차례가 아닌 사람이 나감 → 목록에서만 빼고 게임은 계속
	//  - 지금 차례인 사람이 나감 → 게임 종료(/GAME_OVER LEFT 닉네임). 이후 /WORD 는 GAME_ENDED 로 거절
	//  - 모두 나감 → 다음 사람들이 새로 할 수 있도록 상태 초기화
	void removeFromTurnOrder(UserService user) {
		synchronized (chainLock) {
			int idx = turnOrder.indexOf(user);
			if (idx < 0) return; // 참가 전에 나간 사람
			boolean wasHisTurn = (idx == turnIndex);
			turnOrder.remove(idx);

			if (turnOrder.isEmpty()) {
				resetGame();
				return;
			}
			if (wasHisTurn && gameOverMessage == null) {
				gameOverMessage = Protocol.GAME_OVER + " " + Protocol.LEFT + " " + user.UserName;
				WriteAll(gameOverMessage);
				AppendText("게임 종료: " + user.UserName + " 님이 자기 차례에 나갔습니다.");
				return;
			}
			if (idx < turnIndex) turnIndex--; // 앞사람이 빠지면 번호가 하나씩 당겨져야 같은 사람을 가리킴
			if (turnIndex >= turnOrder.size()) turnIndex = 0;
		}
	}

	// 게임 상태 초기화 (chainLock 안에서 호출). 참가자가 모두 나갔을 때만 사용
	private void resetGame() {
		turnIndex = 0;
		lastWord = null;
		usedWords.clear();
		gameOverMessage = null;
		AppendText("참가자가 모두 나가서 게임 상태를 초기화했습니다.");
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

		// /JOIN 닉네임
		private void Join(String name) {
			String reason = null;
			// 같은 이름 두 명이 동시에 들어오는 걸 막기 위한 방법.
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
			if (reason != null) {
				WriteOne(Protocol.JOIN_FAIL + " " + reason);
				AppendText("[거절] 참가 " + name + " → " + reason);
				return;
			}
			WriteOne(Protocol.JOIN_OK + " " + PlayerId);
			AppendText(UserName + " 참가 (ID " + PlayerId + ")");
			addToTurnOrder(this); // UserVec 잠금을 푼 뒤에 호출 (잠금 순서 chainLock → UserVec 를 지키기 위해)
		}

		// 끝말잇기 규칙 검사, 통과하면 전원에게 /WORD_OK + 다음 /TURN, 실패하면 보낸 사람에게만 /WORD_FAIL
		private void Word(String word) {
			String reason = null;
			// 차례 확인 · 규칙 검사 · 상태 갱신 · 차례 넘기기를 한 번에 처리한다.
			// 두 사람이 동시에 보내도 한 명씩 차례대로 처리되므로, 차례가 꼬이거나 단어가 두 갈래로 갈라지지 않는다.
			synchronized (chainLock) {
				if (gameOverMessage != null) {
					reason = Protocol.GAME_ENDED; // 게임이 이미 끝남
				} else if (turnOrder.isEmpty() || turnOrder.get(turnIndex) != this) {
					reason = Protocol.NOT_YOUR_TURN;
				} else if (word.length() < 2) {
					reason = Protocol.TOO_SHORT;
				} else if (lastWord != null && !WordRule.canFollow(lastWord, word)) { // 두음법칙 포함
					reason = Protocol.WRONG_START;
				} else if (!dictionary.contains(word)) {
					reason = Protocol.NOT_IN_DICT;
				} else if (usedWords.contains(word)) {
					reason = Protocol.ALREADY_USED;
				} else {
					lastWord = word;
					usedWords.add(word);
					WriteAll(Protocol.WORD_OK + " " + UserName + " " + word);
					turnIndex = (turnIndex + 1) % turnOrder.size(); // 다음 사람에게 차례 넘김 (마지막 다음은 처음)
					WriteAll(turnMessage());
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
			removeFromTurnOrder(this); // 차례에서 빼고, 필요하면 다음 사람에게 넘김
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
