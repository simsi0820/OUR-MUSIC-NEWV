# Sync-aware lyrics mismatch policy (isolated, not app-integrated)

## 현재 상태
최신 APK의 분석 내용에 따라 순수 Java 정책과 독립 회귀 테스트를 구현했다.
Android 앱, provider, database 및 playback 코드는 변경하지 않는다.
최신 앱 원본 프로젝트가 이 저장소에 없으므로 **이 코드는 앱에 통합되거나 APK에 포함되지 않았다.**
독립 테스트 실행 성공은 testDebugUnitTest 및 assembleDebug 성공을 의미하지 않는다.

## 정책
- 기존 mismatch 결과만 재평가한다. 일반적인 정상 재생, 비동기 가사 경로, 기존 정상 캐시는 범위 밖이다.
- NFKC/Locale.ROOT 정규화, feat./ft., 일반 Remastered/Live/OST 등 표기 차이 처리 및 caller가 확인한 명시적 alias 매핑을 제공한다. 알 수 없는 KO/EN 표기는 불일치로 단정하지 않는다.
- 규칙상 서로 다른 음원 버전은 같은 녹음으로 자동 간주하지 않는다. 단순히 정상 LRC 시각을 갖는다는 이유만으로 실제 오디오와 동일한 곡이라고 간주하지 않는다.
- 실제 정렬이 독립적으로 확인되면 단일 제목/아티스트/가사/길이 검사로 거절하지 않는다. 서로 충돌하는 신뢰된 증거는 REVIEW 상태로 보내 자동 채택과 자동 격리를 모두 피한다.
- 실제 다른 곡으로 제외하려면 강한 메타데이터 충돌과 독립적인 내용 또는 오디오 불일치 증거가 함께 필요하다.
- 유효하지 않은 payload/복구할 수 없는 시각은 INVALID_INPUT으로 표시하고 곡 불일치와 구별한다.
- 수동 고정과 보호된 고정 트랙은 기존 경로로 보내고 수정하지 않는다.
- 캐시 무효화는 정확한 affected key, 이전 policy revision, MISMATCH 또는 QUARANTINED 상태가 모두 충족되는 경우에만 허용한다.

## 임계값
현재 APK 분석: Normalizer.kt:73, Models.kt:16에서 10초 기준으로 조기 거절.
독립 구현 제안/적용: 0–10초 무감점, 10–30초 최대 0.20 감점, 30–60초 최대 0.40 감점,
60–120초 최대 0.60 감점, 120초 초과 0.60 상한. 길이 차이만으로 제외하지 않는다.
제목/아티스트의 강한 충돌은 명시적인 identity conflict 또는 양쪽 비교 점수가 각각 0.25 이하인 경우로
설정했다. 단, 이 수치만으로는 제외하지 않는다. 이 값은 제품 데이터로 검증해야 하는 신규 제안이며
원본 앱의 임계값이 실제로 변경된 것은 아니다.

## 앱 소스가 확보되면 필요한 통합
1. `Normalizer.kt` 후보 선별에서 제목/버전/아티스트/10초 길이 cutoff 때문에 정상 후보가 사라지는 경로를 확인한다.
   동기 가사 후보에는 텍스트/타임스탬프 확보 전 독립적인 hard reject를 유예한다. provider 순서나 인증은 건드리지 않는다.
2. `Accuracy.kt` assess에서 121–127의 LANGUAGE/DURATION/ARTIST/RIVAL_COPY 일방적 선별을
   sync 검사 이후 결합 판정으로 연결한다. 기존 130–145 가사 sync 검증과 점수는 유지한다.
   실제 audio evidence가 없다면 Timeline.VALID만으로 VERIFIED_MATCH를 설정하지 않는다.
3. `Provider.kt` byTrackArtist, fromRivalAlbum에서 메타데이터 충돌을 관측 증거로 분리하고,
   title/artist의 점수를 새 정책에 전달한다. 단일 [ar:], [ti:], album/version 차이만으로 즉시 제외하지 않는다.
4. `LyricsRepository.kt`의 수동 pin 및 BIGBANG - 붉은 노을 LRCLIB 고정은 기존 분기에서 먼저 처리한다.
   보호된 실제 키/alias 전체를 얻을 수 없으면 캐시 변경을 하지 않는다.
   `loadInOrder$judged`에 적용된 Quarantined hash는 해당 영향받은 키의 이전 정책만 재평가한다.
   `shouldInvalidate`는 판단 함수일 뿐 실제 DB 마이그레이션은 아직 구현/실행되지 않았다.
5. REVIEW는 기존 선택 가능한 공급자 목록의 재확인 상태로 연결한다. 자동 채택하거나 GATE_REJECT 캐시에 넣지 않는다.
6. 실제 앱 및 실험 데이터에서 회귀 검증한 뒤 `./gradlew testDebugUnitTest && ./gradlew assembleDebug`를 실행한다.
   기존 사용자 데이터로 업데이트하려면 기존 앱과 동일한 applicationId 및 서명 조건을 확인한다.
   새 서명으로 빌드하면 기존 설치본의 업데이트가 불가능할 수 있다. 비밀키는 저장소에 커밋하지 않는다.

## 재현 가능한 테스트
`bash sync-gate-patch/run-tests.sh`

로컬 JVM 실측: 32개 실행, 32개 통과, 0개 실패.
합성 데이터 기반 독립 테스트로 오디오 자체의 정렬이나 Android 통합은 검증하지 않았다.
실제 Gradle 앱 테스트 및 설치 APK 빌드는 최신 원본 프로젝트 미확보로 미실행이다.
