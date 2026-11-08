//WordChainServer.java (끝말잇기 서버) - 수업 예제 JavaChatServer 구조 기반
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

	private String lastWord = null; // 마지막으로 인정된 단어 (null = 아직 첫 단어 전)
	private final HashSet<String> usedWords = new HashSet<>(); // 이미 나온 단어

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
		}

		// 끝말잇기 규칙 검사, 통과하면 전원에게 /WORD_OK, 실패하면 보낸 사람에게만 /WORD_FAIL
		private void Word(String word) {
			String reason = null;
			// 두 사람이 동시에 내도 하나만 인정되고, 인정된 순서대로 전원에게 전달된다

			if (word.length() < 2) {
				reason = Protocol.TOO_SHORT;

			} else if (lastWord != null && word.charAt(0) != lastWord.charAt(lastWord.length() - 1)) {
				reason = Protocol.WRONG_START;
			} else if (!dictionary.contains(word)) {
				reason = Protocol.NOT_IN_DICT;
			} else if (usedWords.contains(word)) {
				reason = Protocol.ALREADY_USED;
			} else {
				lastWord = word;
				usedWords.add(word);
				WriteAll(Protocol.WORD_OK + " " + UserName + " " + word);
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
