
import java.io.*;
import java.net.Socket;

public class ClientConnection {

    private Socket socket;
    private BufferedReader reader;
    private PrintWriter writer;

    // 서버에 연결
    public void connect(String host, int port)
            throws IOException {

        socket = new Socket(host, port);

        reader = new BufferedReader(
            new InputStreamReader(
                socket.getInputStream(), "UTF-8"
            )
        );

        writer = new PrintWriter(
            new OutputStreamWriter(
                socket.getOutputStream(), "UTF-8"
            ), true
        );
    }

    // 서버에 메시지 전송
    public void send(String message) {
        if (writer == null) {
            throw new IllegalStateException(
                "서버에 연결되지 않았습니다."
            );
        }

        writer.println(message);
    }

    // 서버에서 메시지 수신
    public String receive() throws IOException {
        if (reader == null) {
            throw new IllegalStateException(
                "서버에 연결되지 않았습니다."
            );
        }

        return reader.readLine();
    }

    // 연결 종료
    public void close() throws IOException {
        if (socket != null) {
            socket.close();
        }
    }
}
