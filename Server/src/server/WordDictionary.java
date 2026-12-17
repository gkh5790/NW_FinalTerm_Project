package server;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 단어 사전 : 우리말샘 Open API (국립국어원, opendict.korean.go.kr) 로 단어를 확인한다.
 *
 * check() 는 이전에 확인한 결과(캐시) → 우리말샘 API 순서로 확인한다.
 * 인증키(apikey.txt)가 없거나 API 호출이 실패하면 ERROR 를 돌려주고, 서버는 /WORD_FAIL DICT_ERROR 로 거절한다.
 *
 * check() 는 여러 방의 스레드가 동시에 부를 수 있으므로, 결과를 기억하는 Set 은 동시에 써도 안전한 것을 사용한다.
 */
public class WordDictionary {
	/** 사전 확인 결과 */
	public enum Result { FOUND, NOT_FOUND, ERROR }

	// 우리말샘 사전 검색 API 주소 (테스트에서 가짜 서버 주소로 바꿀 수 있게 static 변수로 둠)
	static String apiUrl = "https://opendict.korean.go.kr/api/search";
	private static final Duration TIMEOUT = Duration.ofSeconds(3); // API 응답을 기다리는 최대 시간

	private final Set<String> apiFound = ConcurrentHashMap.newKeySet(); // API 에서 "있음"으로 확인된 단어 (다시 묻지 않음)
	private final Set<String> apiNotFound = ConcurrentHashMap.newKeySet(); // API 에서 "없음"으로 확인된 단어

	private String apiKey = null; // null 이면 사전을 쓸 수 없음
	private HttpClient http = null;
	private Consumer<String> log = s -> {}; // 서버 로그 창에 남기기 위한 함수 (서버가 설정)

	public void setLogger(Consumer<String> log) {
		this.log = log;
	}

	/**
	 * 우리말샘 인증키 파일 읽기 (첫 번째 줄에 키만 적음).
	 * 인증키는 GitHub 에 올라가지 않도록 .gitignore 에 apikey.txt 를 등록해 둔다.
	 * @return 키를 읽었는지
	 */
	public boolean loadApiKey(String path) {
		Path p = Paths.get(path);
		if (!Files.exists(p)) return false;
		try {
			for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
				String k = line.replace("﻿", "").trim(); // 메모장 BOM 제거
				if (!k.isEmpty() && !k.startsWith("#")) {
					apiKey = k;
					http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
					return true;
				}
			}
		} catch (IOException e) {
			log.accept("인증키 파일 읽기 실패: " + e.getMessage());
		}
		return false;
	}

	public boolean isReady() {
		return apiKey != null;
	}

	/** 사전에 있는 단어인가 (캐시 → 우리말샘 API) */
	public Result check(String word) {
		if (!isHangul(word)) return Result.NOT_FOUND; // 완성형 한글이 아니면 물어볼 필요 없음
		if (apiFound.contains(word)) return Result.FOUND;
		if (apiNotFound.contains(word)) return Result.NOT_FOUND;
		if (apiKey == null) {
			log.accept("[사전 API] 인증키가 없어 확인할 수 없음 (" + word + ")");
			return Result.ERROR;
		}

		Result r = searchOpenDict(word);
		if (r == Result.FOUND) apiFound.add(word);
		else if (r == Result.NOT_FOUND) apiNotFound.add(word); // 오류는 기억하지 않음 (다음에 다시 물어봄)
		return r;
	}

	/**
	 * 우리말샘 사전 검색. 정확히 일치하는(method=exact) 일반어(type3=general) 단어(type1=word) 중 명사(pos=1)가 있는지.
	 */
	private Result searchOpenDict(String word) {
		String url = apiUrl
				+ "?key=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8)
				+ "&q=" + URLEncoder.encode(word, StandardCharsets.UTF_8)
				+ "&req_type=json&advanced=y&target=1&method=exact"
				+ "&type1=word&type3=general&pos=1&num=10";
		try {
			HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
			HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			String body = res.body();

			// 오류 응답 예) {"error":{"error_code":20,"message":"Unregistered key"}}
			if (res.statusCode() != 200 || body.contains("\"error\"")) {
				log.accept("[사전 API] 오류 (" + word + "): HTTP " + res.statusCode() + " " + shorten(body));
				return Result.ERROR;
			}
			// 정상 응답 예) {"channel":{"item":[{"word":"바나나", ...}], "total":1, ...}}
			Matcher m = Pattern.compile("\"total\"\\s*:\\s*\"?(\\d+)").matcher(body);
			if (!m.find()) {
				log.accept("[사전 API] 응답 형식을 알 수 없음 (" + word + "): " + shorten(body));
				return Result.ERROR;
			}
			boolean found = Integer.parseInt(m.group(1)) > 0;
			log.accept("[사전 API] " + word + " → " + (found ? "있음" : "없음"));
			return found ? Result.FOUND : Result.NOT_FOUND;
		} catch (IOException e) {
			log.accept("[사전 API] 연결 실패 (" + word + "): " + e.getMessage());
			return Result.ERROR;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Result.ERROR;
		}
	}

	private static String shorten(String s) {
		return s.length() > 120 ? s.substring(0, 120) + "..." : s;
	}

	/** 완성형 한글(가~힣)로만 이루어졌는지 */
	public static boolean isHangul(String s) {
		for (char ch : s.toCharArray()) {
			if (ch < '가' || ch > '힣') return false;
		}
		return true;
	}
}
