package server;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;


public class WordDictionary {
	private final Set<String> words = new HashSet<>(); // 검색 O(1)

	public int load(String path) throws IOException {
		try (BufferedReader br = Files.newBufferedReader(Paths.get(path), StandardCharsets.UTF_8)) {
			String line;
			while ((line = br.readLine()) != null) {
				String w = line.replace("﻿", "").trim(); 
				if (w.isEmpty() || w.startsWith("#")) continue; // 빈 줄, 주석
				if (w.length() < 2 || !isHangul(w)) continue; // 2글자 이상 한글 단어만
				words.add(w); 
			}
		}
		return words.size();
	}

	public boolean contains(String word) {
		return words.contains(word);
	}

	public int size() {
		return words.size();
	}

	public static boolean isHangul(String s) {
		for (char ch : s.toCharArray()) {
			if (ch < '가' || ch > '힣') return false;
		}
		return true;
	}
}
