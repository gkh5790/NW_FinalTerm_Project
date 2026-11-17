
import java.io.IOException;

public class ConnectionTest {

    public static void main(String[] args) {

        ClientConnection connection = new ClientConnection();

        try {
            connection.connect("localhost", 5001);

            System.out.println("서버 연결 성공!");


connection.send("HELLO");

System.out.println("메시지 전송 완료");

// 서버에서 보낸 응답 받기
String response = connection.receive();

System.out.println("서버 응답: " + response);


        } catch (IOException e) {
            System.out.println("서버 연결 실패");
            System.out.println(e.getMessage());

        } finally {
            try {
                connection.close();
            } catch (IOException e) {
                System.out.println("연결 종료 중 오류 발생");
            }
        }
    }
}
