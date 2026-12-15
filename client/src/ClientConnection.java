import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 서버와 메시지를 주고받는 통신 전용 클래스.
 * 팀원 서버가 DataInputStream.readUTF() / DataOutputStream.writeUTF()를
 * 사용하므로 클라이언트도 같은 방식으로 송수신해야 한다.
 */
public class ClientConnection {

    private Socket socket;
    private DataInputStream input;
    private DataOutputStream output;

    // 지정한 IP와 포트로 TCP 연결 (연결이 없으면 최대 3초 후 실패)
    public void connect(String host, int port) throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 3000);

        input = new DataInputStream(socket.getInputStream());
        output = new DataOutputStream(socket.getOutputStream());
    }

    // 서버에 문자열 명령 전송. 여러 스레드의 전송이 섞이지 않도록 synchronized 사용.
    public synchronized void send(String message) throws IOException {
        if (output == null) {
            throw new IOException("서버에 연결되지 않았습니다.");
        }
        output.writeUTF(message);
        output.flush();
    }

    // 서버 응답 수신. 메시지가 도착할 때까지 기다릴 수 있으므로 별도 스레드에서 호출.
    public String receive() throws IOException {
        if (input == null) {
            throw new IOException("서버에 연결되지 않았습니다.");
        }
        return input.readUTF();
    }

    // 소켓 종료: 입력/출력 스트림도 함께 닫힌다.
    public void close() throws IOException {
        if (socket != null) {
            socket.close();
        }
    }
}
