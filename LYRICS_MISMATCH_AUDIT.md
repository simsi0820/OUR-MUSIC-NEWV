# 가사 불일치 오탐 — 원인 분석 (수정 전)

상태: 최신 실행 APK의 읽기 전용 분석 완료, 동일 버전 원본 프로젝트 미확보. 이 문서는 패치 또는 빌드 완료를 의미하지 않는다. 원본 프로젝트가 없는 상태에서 이전 버전으로 교체하지 않는다.

## 확인된 원인 (APK DEX 디버그 파일명·줄 번호)

| 파일/함수 | 줄 | 확인 결과 |
|---|---:|---|
| Accuracy.kt / assess | 121–122 | 언어 판단에서 LANGUAGE로 조기 거절 가능 |
| Accuracy.kt / assess | 123 | strictDuration에서 fitsDuration 실패 시 DURATION으로 즉시 반환 |
| Accuracy.kt / assess | 124–125 | matchedArtist, headerArtist를 확인하고 byTrackArtist 실패 시 ARTIST로 즉시 반환 |
| Accuracy.kt / assess | 126–127 | 별도 RIVAL_COPY 조기 거절 |
| Accuracy.kt / assess | 130–145 | 위 조기 거절 이후에 wordSyncValid, lineSyncValid 호출 및 점수 계산 |
| Models.kt / fitsDuration | 15–18 | 매칭 duration 오차 허용 범위 ±10,000ms. 초과 시 실패. 마지막 가사 시간과 재생 길이도 확인 |
| Normalizer.kt / LyricsNormalizer.score | 68–70 | 입력 제목의 버전 태그 집합 차이를 독립 확인하고 후보를 탈락시킬 수 있음 |
| Normalizer.kt / LyricsNormalizer.score | 71–73 | 절대 duration 오차 >10,000ms이면 후보 점수 반환 전 탈락 |
| Normalizer.kt / LyricsNormalizer.score | 74–83 | 제목 및 아티스트 비교, 길이 기반 점수 계산. KO/EN 표기 alias 보강 필요 |
| Normalizer.kt / 정적 초기화 | 10–19 | feat/ft/featuring, remaster, 괄호 표기, live/remix/cover 등 처리용 정규식 존재 |
| Provider.kt / byTrackArtist | 54–58 | header album과 matchedArtist/headerArtist를 확인 |
| Provider.kt / fromRivalAlbum | 70–71 | 현재 앨범과 다른 명시된 rival album 검사 |
| Provider.kt / classify | 42 | GATE_REJECT 결과 문자열 매핑 |
| LyricsSession.kt / ProviderState.<clinit> | 23 | 사용자 표시 문자열 “이 곡과 맞지 않아 제외” 매핑 |
| LyricsRepository.kt / loadInOrder$judged | 109–111 | 기존 Quarantined hash와 가사 hash가 같으면 QUARANTINED 상태가 다시 적용될 수 있음 |
| LyricsRepository.kt / loadFrom | 259 | 기존 PINNED_MANUAL 처리 위치. 변경 금지 |

위 줄 번호는 컴파일된 APK의 디버그 라인 매핑이다. 최신 원본 파일의 전체 경로는 미확인이다. titleScore, artistScore, lyricSimilarity라는 독립 임계값과 [ti:] 헤더의 실제 판정 경로는 확인되지 않았으므로 추정치를 사실로 제시하지 않는다.

## 변경안 (미적용)

1. 실제 오디오와의 정렬 증거와 단순히 시간 범위 내에 있는 LRC 타임스탬프를 구분한다. 시간 형식이 정상이라는 사실 하나만으로 곡이 일치한다고 판단하지 않는다.
2. 충분한 정렬 증거가 있으면 언어/제목/아티스트/앨범/버전 검사 하나만으로 거절하지 않는다. NFKC, 대소문자 통일, feat/ft 및 일반 버전 표기, 검증된 별칭으로 비교하되 실제 다른 음원 버전은 구분한다.
3. ±10초 하드 컷 폐지: 초기 제안으로 10초 이하는 무감점, 10–30초 점진 감점, 30–60초 추가 확인, 60초 초과는 다른 증거와 함께 판단한다. 실제 값은 회귀 데이터로 결정한다. 유효한 정렬을 메타데이터 길이 차이 하나로 거절하지 않는다.
4. 손상된/빈/HTML 데이터는 별도 무효 입력 처리로 유지하고, 실제 곡 불일치 거절은 독립적인 강한 충돌 증거를 조합한다.
5. 영향받은 키의 이전 mismatch/quarantine 상태만 재평가하도록 정책 버전을 도입한다. 정상 Hit, PINNED_MANUAL, BIGBANG - 붉은 노을 LRCLIB 고정은 그대로 둔다. quarantine 전체 삭제 금지.

## 회귀 테스트 계획

- 한국어/영어 표기, feat., 버전 차이가 있지만 정렬이 확인된 가사 → 통과
- duration 차이 9초, 11초, 30초, 60초 및 경계 값 → 정상 정렬을 이유 없이 거절하지 않음
- 정상 타임스탬프를 가진 다른 곡, 강한 메타데이터·내용 충돌 → 제외
- 실제 정렬이 확인되지 않은 단순 단조 증가 타임스탬프 → 자동 일치 처리 금지
- 손상/빈/HTML payload → 무효 입력 처리 유지
- 기존 pin, PINNED_MANUAL, 정상 cache hit 불변 확인
- 영향을 받은 mismatch/quarantine만 재검증하고 관련 없는 키는 유지

## 빌드 상태

- 앱 소스 변경: 0개 (최신 원본 미확보)
- 실제 임계값 변경: 0개
- testDebugUnitTest: 미실행 (0 tests executed, pass/fail 미측정)
- assembleDebug: 미실행 (동일 버전 Gradle 프로젝트 미확보)

최신 Android Studio 프로젝트를 확보한 후 먼저 실제 파일 및 함수와 대조하고, 변경 파일 범위를 최소화한 뒤 `./gradlew testDebugUnitTest && ./gradlew assembleDebug` 실행 결과를 기록한다.