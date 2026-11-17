
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class TestServer {

    public static void main(String[] args) {

        try (ServerSocket server = new ServerSocket(5001)) {

            System.out.println("테스트 서버 실행 중...");
            System.out.println("클라이언트 접속 대기 중...");

            try (Socket client = server.accept();
                 BufferedReader reader = new BufferedReader(
                     new InputStreamReader(
                         client.getInputStream(),
                         StandardCharsets.UTF_8
                     )
                 );
                 PrintWriter writer = new PrintWriter(
                     new OutputStreamWriter(
                         client.getOutputStream(),
                         StandardCharsets.UTF_8
                     ), true)
            ) {

                System.out.println("클라이언트 연결 성공!");

                String message = reader.readLine();
                System.out.println("받은 메시지: " + message);

                writer.println("HELLO_OK");
            }

        } catch (IOException e) {
            System.out.println("서버 오류: " + e.getMessage());
        }
    }
}
