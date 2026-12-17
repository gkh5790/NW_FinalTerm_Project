import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 서버와 메시지를 주고받는 통신 전용 클래스.
 * 서버와 동일하게 readUTF / writeUTF를 사용한다.
 */
public class ClientConnection {

    private Socket socket;
    private DataInputStream input;
    private DataOutputStream output;

    // TCP 서버 연결
    public void connect(
            String host,
            int port
    ) throws IOException {

        socket = new Socket();

        socket.connect(
                new InetSocketAddress(host, port),
                3000
        );

        input = new DataInputStream(
                socket.getInputStream()
        );

        output = new DataOutputStream(
                socket.getOutputStream()
        );
    }

    // 입장 응답을 기다리는 최대 시간 설정
    public void setReadTimeout(
            int milliseconds
    ) throws IOException {

        socket.setSoTimeout(milliseconds);
    }

    // 서버에 메시지 전송
    public synchronized void send(
            String message
    ) throws IOException {

        if (output == null) {
            throw new IOException(
                    "서버에 연결되지 않았습니다."
            );
        }

        output.writeUTF(message);
        output.flush();
    }

    // 서버 메시지 수신
    public String receive() throws IOException {

        if (input == null) {
            throw new IOException(
                    "서버에 연결되지 않았습니다."
            );
        }

        return input.readUTF();
    }

    // 소켓 연결 종료
    public void close() throws IOException {

        if (socket != null) {
            socket.close();
        }
    }
}