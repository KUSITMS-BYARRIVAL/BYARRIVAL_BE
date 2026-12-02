package com.byarrival.domain.article.service;

import com.byarrival.domain.ai.service.AiTextMatcher;
import com.byarrival.domain.article.dto.ArticleSummaryOutput;
import com.byarrival.domain.article.entity.ArticleDifficulty;
import com.byarrival.domain.article.exception.ArticleSummaryInvalidException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * AI 요약 응답을 저장 전에 검증한다(AI-02). 프롬프트에 규칙이 있어도 AI가 어길 수 있어 서버에서 다시 확인한다.
 * 실패하면 어긴 규칙을 모두 모아 예외 메시지로 돌려준다. 재요청할 때 이 메시지를 AI에게 그대로 알려 준다.
 * 근거 구절·숫자·문장 수처럼 본문을 다시 봐야 고칠 수 있는 규칙을 어겼는지도 함께 알려 준다.
 */
@Component
public class ArticleSummaryValidator {

    public static final int SENTENCE_COUNT = 3;
    public static final int MAX_SENTENCE_LENGTH = 30;
    public static final int MAX_ONE_LINE_LENGTH = 40;
    // 키워드 개수와 글자 수는 명세에 없어 가정한 값이다(2026-11-10). 기획 확정 후 바꾼다
    public static final int KEYWORD_COUNT = 3;
    public static final int MAX_KEYWORD_LENGTH = 10;
    // 문체는 "~했습니다/~입니다"로 고정한다(2026-11-10 AI 파트 기준)
    private static final String POLITE_ENDING = "니다";
    // 근거 구절이 너무 짧으면 본문 아무 데나 들어맞는다
    private static final int MIN_EVIDENCE_LENGTH = 8;

    // true면 근거 구절은 맞는데 요약 문장의 숫자만 구절에 없을 때, 본문 없이 고치는 수선(repair)으로 처리한다.
    // 숫자를 빼는 일은 본문이 없어도 되므로 본문 전체를 다시 보내는 재작성보다 싸다(2026-12-03).
    // false는 로컬 실험에서 수정 전과 비교할 때만 쓴다
    private final boolean repairMissingNumbers;

    @Autowired
    public ArticleSummaryValidator() {
        this(true);
    }

    ArticleSummaryValidator(boolean repairMissingNumbers) {
        this.repairMissingNumbers = repairMissingNumbers;
    }
    private static final Pattern TITLE_IGNORABLE = Pattern.compile("[\\p{IsPunctuation}\\p{IsWhite_Space}]");

    /**
     * @return 앞뒤 공백을 뗀 한 줄 요약, 3문장, 핵심 키워드
     */
    public ValidatedSummary validate(ArticleSummaryOutput output, String title, String content,
        ArticleDifficulty difficulty) {
        Problems problems = new Problems();
        if (output == null) {
            problems.needArticle("응답이 비어 있습니다.");
            throw problems.toException();
        }
        if (!sameTitle(title, output.title())) {
            problems.add("title을 입력받은 제목과 똑같이 쓰세요: \"" + output.title() + "\"");
        }
        if (difficulty != output.difficulty()) {
            problems.add("difficulty를 입력값 " + difficulty + "로 쓰세요.");
        }

        String oneLine = checkSentence(output.oneLine(), MAX_ONE_LINE_LENGTH, "oneLine", title, problems);

        List<String> summary = output.summary();
        List<String> sentences = new ArrayList<>();
        if (summary == null || summary.size() != SENTENCE_COUNT) {
            problems.needArticle("summary는 정확히 " + SENTENCE_COUNT + "문장이어야 합니다.");
        } else {
            for (int i = 0; i < summary.size(); i++) {
                sentences.add(checkSentence(summary.get(i), MAX_SENTENCE_LENGTH,
                    "summary " + (i + 1) + "번 문장", title, problems));
            }
        }

        List<String> keywords = checkKeywords(output.keywords(), problems);

        checkGrounding(oneLine, sentences, output.evidence(), title, content, problems);

        if (!problems.isEmpty()) {
            throw problems.toException();
        }
        return new ValidatedSummary(oneLine, List.copyOf(sentences), keywords);
    }

    // 제목은 확인용으로만 받는다. AI가 공백이나 따옴표·말줄임표·대시 같은 문장 부호를 바꿔 옮겨도 같은 제목으로 본다.
    // 근거 검증용 정규화(AiTextMatcher)는 숫자 부호·소수점을 지키느라 일부 문장 부호만 지우므로 제목은 따로 정규화한다
    private static boolean sameTitle(String title, String written) {
        return written != null && normalizeTitle(title).equals(normalizeTitle(written));
    }

    // 전각 문자를 반각으로 맞추고, 유니코드 문장 부호와 공백을 모두 지운다
    private static String normalizeTitle(String text) {
        return TITLE_IGNORABLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("");
    }

    private String checkSentence(String text, int maxLength, String name, String title, Problems problems) {
        if (text == null || text.isBlank()) {
            problems.needArticle(name + "이 비어 있습니다.");
            return null;
        }
        String stripped = withPeriod(text.strip());
        int length = length(stripped);
        if (length > maxLength) {
            problems.add(name + "이 " + length + "자입니다. 공백 포함 " + maxLength + "자 이내로 줄이세요: \""
                + stripped + "\"");
        }
        if (!endsPolitely(stripped)) {
            problems.add(name + "을 \"~했습니다/~입니다\"처럼 \"니다\"로 끝내세요: \"" + stripped + "\"");
        }
        // 서버가 붙인 마침표 때문에 제목을 그대로 옮긴 문장을 놓치지 않도록 마침표를 붙이기 전 문장과도 비교한다
        if (stripped.equals(title.strip()) || text.strip().equals(title.strip())) {
            problems.add(name + "이 제목을 그대로 반복합니다. 다른 말로 쓰세요.");
        }
        return stripped;
    }

    /**
     * 요약이 원문에 근거하는지 추가 AI 호출 없이 확인한다(2026-11-17). 근거 구절은 원문에 그대로 있어야 하고,
     * 요약 문장의 숫자는 그 문장의 근거 구절에, 한 줄 요약의 숫자는 원문이나 제목에 있어야 한다.
     * 원문에 없는 숫자를 지어내는 것을 막는다. 표현을 바꿔 뜻을 틀리게 쓴 경우는 잡지 못한다.
     */
    private void checkGrounding(String oneLine, List<String> sentences, List<String> evidence, String title,
        String content, Problems problems) {
        Set<String> sourceNumbers = new HashSet<>(AiTextMatcher.numbersOf(content));
        sourceNumbers.addAll(AiTextMatcher.numbersOf(title));
        if (oneLine != null) {
            Set<String> missing = missingNumbers(oneLine, sourceNumbers);
            if (!missing.isEmpty()) {
                problems.needArticle("oneLine의 숫자 " + missing + "가 기사 본문에 없습니다. 본문에 적힌 숫자를 그대로 쓰세요.");
            }
        }
        if (evidence == null || evidence.size() != SENTENCE_COUNT) {
            problems.needArticle("evidence는 summary 문장마다 하나씩 정확히 " + SENTENCE_COUNT + "개여야 합니다.");
            return;
        }
        for (int i = 0; i < evidence.size(); i++) {
            String quote = evidence.get(i) == null ? "" : evidence.get(i).strip();
            String normalizedQuote = AiTextMatcher.normalize(quote);
            boolean tooShort = AiTextMatcher.length(normalizedQuote) < MIN_EVIDENCE_LENGTH;
            if (tooShort || !AiTextMatcher.containsQuote(content, quote)) {
                problems.needArticle("evidence " + (i + 1) + "번이 기사 본문에 없습니다. 본문 구절을 고치지 말고 글자 그대로 옮기세요: \""
                    + quote + "\"");
                continue;
            }
            if (i < sentences.size() && sentences.get(i) != null) {
                Set<String> missing = missingNumbers(sentences.get(i), AiTextMatcher.numbersOf(quote));
                if (missing.isEmpty()) {
                    continue;
                }
                if (repairMissingNumbers) {
                    // 근거 구절은 본문과 맞았으므로 구절은 그대로 두고 문장에서 숫자만 빼게 한다
                    problems.add("summary " + (i + 1) + "번 문장의 숫자 " + missing + "가 evidence " + (i + 1)
                        + "번 구절에 없습니다: \"" + quote + "\". evidence는 그대로 두고, 이 숫자를 summary "
                        + (i + 1) + "번 문장에서 빼고 다시 쓰세요.");
                } else {
                    problems.needArticle("summary " + (i + 1) + "번 문장의 숫자 " + missing + "가 evidence " + (i + 1)
                        + "번 구절에 없습니다. 근거 구절에 적힌 숫자를 그대로 쓰세요.");
                }
            }
        }
    }

    private static Set<String> missingNumbers(String text, Set<String> sourceNumbers) {
        Set<String> missing = new TreeSet<>(AiTextMatcher.numbersOf(text));
        missing.removeAll(sourceNumbers);
        return missing;
    }

    // "니다"로 끝나고 마침표만 빠진 문장은 서버가 마침표를 붙인다. 다시 요청하지 않아도 되는 차이라서다(2026-11-23).
    // 마침표도 글자 수에 들어가므로 붙인 뒤에 글자 수를 잰다
    private static String withPeriod(String sentence) {
        return sentence.endsWith(POLITE_ENDING) ? sentence + "." : sentence;
    }

    // 마침표는 있어도 없어도 된다
    private boolean endsPolitely(String sentence) {
        String body = sentence.endsWith(".") ? sentence.substring(0, sentence.length() - 1) : sentence;
        return body.endsWith(POLITE_ENDING);
    }

    private List<String> checkKeywords(List<String> keywords, Problems problems) {
        if (keywords == null || keywords.size() != KEYWORD_COUNT) {
            problems.add("keywords는 정확히 " + KEYWORD_COUNT + "개여야 합니다.");
            return List.of();
        }
        List<String> stripped = new ArrayList<>();
        for (String keyword : keywords) {
            if (keyword == null || keyword.isBlank()) {
                problems.add("빈 keyword가 있습니다.");
                continue;
            }
            String value = keyword.strip();
            if (length(value) > MAX_KEYWORD_LENGTH) {
                problems.add("keyword \"" + value + "\"가 " + MAX_KEYWORD_LENGTH + "자를 넘습니다.");
            }
            if (value.startsWith("#")) {
                problems.add("keyword \"" + value + "\" 앞의 #을 빼세요.");
            }
            stripped.add(value);
        }
        if (stripped.stream().distinct().count() != stripped.size()) {
            problems.add("keywords가 중복됩니다.");
        }
        return List.copyOf(stripped);
    }

    // 한글 음절은 코드포인트 하나가 한 글자다. 이모지 같은 서로게이트 쌍도 한 글자로 센다
    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    // 어긴 규칙과, 그중 본문을 다시 봐야 고칠 수 있는 규칙이 있는지
    private static final class Problems {

        private final List<String> messages = new ArrayList<>();
        private boolean needsArticle;

        // 글자 수·어미·제목·키워드처럼 이전 답만 보고 고칠 수 있는 규칙
        void add(String message) {
            messages.add(message);
        }

        void needArticle(String message) {
            messages.add(message);
            needsArticle = true;
        }

        boolean isEmpty() {
            return messages.isEmpty();
        }

        ArticleSummaryInvalidException toException() {
            return new ArticleSummaryInvalidException(String.join("\n", messages), needsArticle);
        }
    }

    public record ValidatedSummary(String oneLine, List<String> sentences, List<String> keywords) {
    }
}
