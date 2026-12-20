> **개인 회고·리팩터링 저장소 안내**
> 본 저장소는 팀 프로젝트 종료 시점의 원본([TheCampingLog/campinglog-back-server](https://github.com/TheCampingLog/campinglog-back-server), 기준 커밋 `b79e1a2`)을 보존한 상태에서, 본인이 담당했던 `board` 모듈의 결함을 정적 진단 → 최소 수정 → Before/After 실측으로 개선한 개인 Fork입니다. 아래 기존 팀 README 원문은 그대로 유지했습니다.

---

## 팀 종료 후 개인 회고·리팩터링 기록 (`board` 모듈)

| PR | 과제 | 핵심 문제 (Before) | 개선 및 실측 결과 (After, H2 MariaDB 모드) |
|---|---|---|---|
| **[PR #1](https://github.com/Back-Hoon/campinglog-back-server/pull/1)** | **D01 · 작성자 소유권 검증** (`de1ee96` / 머지 `79ec5f4`) | 글 삭제·댓글 수정/삭제에 요청자 대조 누락 → 타인·누락 요청 30/50건이 `204`/`200`으로 통과해 DB 1~3행 삭제·변조 | `@AuthenticationPrincipal` 기반 서비스 소유권 검증 적용 (`board` 5파일). **D01 53/53 통과**, 타인·누락 전부 **403 + DB 변경 0행**, 글 삭제 SQL **8건** (`SELECT 3 + DELETE 5`) |
| **[PR #2](https://github.com/Back-Hoon/campinglog-back-server/pull/2)** | **D03 · 좋아요 동시성·비관적 락** (`c1bf5a5` / 머지 `e2b7814`) | 동일 회원 동시 요청 시 HTTP 500 12건, 서로 다른 회원 20명 동시 추가 시 `likeCount` **2·2·3/20** (갱신 손실) | `BoardRepository` `@Lock(PESSIMISTIC_WRITE)` 전용 조회로 추가·취소 직렬화 (`board` 3파일). 180 동시 요청 **HTTP 500 12→0건**, 20명 동시 추가 **20·20·20 (오차 0)**, 10취소+10추가 교차 **10·10·10 (오차 0)**, **D03 15/15 통과** |

- **회귀 검증**: 지정 Board 스위트 기준 **107/110 통과** (원본 `b79e1a2`부터 존재하던 선행 결함 3건 — 검색 테스트 조건 불일치 1건, `Comment.getCreatedAt()==null` NPE 2건 — 외 신규 회귀 **0건**).
- **검증 한계**: 본 실측은 로컬 JDK 21 · H2(`MODE=MariaDB`) · MockMvc 환경 기준이며, 실운영 MariaDB 격리 수준/InnoDB 교착 가능성·실제 JWT 필터·다른 쓰기 경로와의 `likeCount` 간섭은 별도 검증 과제로 분리했습니다.

### 로컬 재현 명령 (D01 + D03, 68/68 통과)
```sh
BASE_URL=http://localhost:9999 \
CAMP_KEY=dummy \
H2_DB_USERNAME=sa H2_DB_PASSWORD="" \
JWT_EXPIRATION=3600000 JWT_ISSUER=test \
JWT_SECRET_KEY=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY= \
REFRESH_SECRET_KEY=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY= \
REFRESH_EXPRIATION=86400000 \
K_CLIENT_ID=dummy K_CLIENT_SECRET=dummy \
SPRING_DATASOURCE_URL="jdbc:h2:mem:testdb;MODE=MariaDB;DB_CLOSE_DELAY=-1" \
SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.h2.Driver \
SPRING_DATASOURCE_USERNAME=sa SPRING_DATASOURCE_PASSWORD="" \
SPRING_JPA_HIBERNATE_DDL_AUTO=create-drop \
  ./mvnw test -Dtest="BoardAuthorizationD01Tests,BoardLikeConcurrencyD03Tests"
```

---
# CampingLog
캠핑 정보와 캠핑장 리뷰
<br>
## 목차
- [개발 환경](#개발-환경)
- [커밋 타입](#커밋-타입)
- [브랜치 전략](#브랜치-전략)
- [add와 implement의 차이](#add와-implemnt의-차이점)
- [modify와 fix와 correct의 차이점](#modify와-fix와-correct의-차이점)

---
<br>

## 💻 개발 환경

### 🧠 BACKEND
![Java](https://img.shields.io/badge/Java-007396?style=flat-square&logo=openjdk&logoColor=white)![버전](https://img.shields.io/badge/22.0.2-555555?style=flat-square)
![SpringBoot](https://img.shields.io/badge/SpringBoot-6DB33F?style=flat-square&logo=spring&logoColor=white)![버전](https://img.shields.io/badge/3.5.4-555555?style=flat-square)
![SpringSecurity](https://img.shields.io/badge/Security-6DB33F?style=flat-square&logo=springsecurity&logoColor=white)![버전](https://img.shields.io/badge/6.3.1-555555?style=flat-square)
![JPA](https://img.shields.io/badge/JPA-FF7F50?style=flat-square)![버전](https://img.shields.io/badge/3.1.0-555555?style=flat-square)
![Lombok](https://img.shields.io/badge/Lombok-800080?style=flat-square)![버전](https://img.shields.io/badge/1.18.30-555555?style=flat-square)

### 🛠️ 개발 도구
![IntelliJ](https://img.shields.io/badge/IDEA-000000?style=flat-square&logo=intellijidea)![버전](https://img.shields.io/badge/2025.1.1.1-555555?style=flat-square)
![Maven](https://img.shields.io/badge/Maven-C71A36?style=flat-square&logo=apachemaven)![버전](https://img.shields.io/badge/3.9.6-555555?style=flat-square)
![MariaDB](https://img.shields.io/badge/MariaDB-003545?style=flat-square&logo=mariadb)![버전](https://img.shields.io/badge/10.6.22-555555?style=flat-square)
![h2](https://img.shields.io/badge/H2_database-09476B?style=flat-square&logo=H2-database&logoColor=white)
![JUnit5](https://img.shields.io/badge/JUnit5-25A162?style=flat-square&logo=junit5&logoColor=white)
![Postman](https://img.shields.io/badge/Postman-FF6C37?style=flat-square&logo=postman&logoColor=white)

### 🤝 협업 환경
![Jira](https://img.shields.io/badge/Jira-0052CC?style=flat-square&logo=jira&logoColor=white)
![Confluence](https://img.shields.io/badge/Confluence-172B4D?style=flat-square&logo=confluence&logoColor=white)
![Google Sheets](https://img.shields.io/badge/Google_Sheets-34A853?style=flat-square&logo=googlesheets&logoColor=white)
![draw.io](https://img.shields.io/badge/draw.io-F08705?style=flat-square)
![slack](https://img.shields.io/badge/Slack-69D3A7?style=flat-square)
![Figma](https://img.shields.io/badge/Figma-F24E1E?style=flat-square&logo=figma&logoColor=white)
![Git](https://img.shields.io/badge/Git-F05032?style=flat-square&logo=git&logoColor=white)
![GitHub](https://img.shields.io/badge/GitHub-181717?style=flat-square&logo=github&logoColor=white)

### 📦 운영 환경

![Docker](https://img.shields.io/badge/Docker-2496ED?style=flat-square&logo=Docker&logoColor=white)
![Jenkins](https://img.shields.io/badge/Jenkins-D24939?style=flat-square&logo=Jenkins&logoColor=white)
![Ubuntu](https://img.shields.io/badge/Ubuntu-E95420?style=flat-square&logo=ubuntu&logoColor=white)
![Nginx](https://img.shields.io/badge/Nginx-009639?style=flat-square&logo=nginx&logoColor=white)



<br/>

## 커밋 타입
| 타입       | 설명                                      | 예시                                               |
|------------|-------------------------------------------|----------------------------------------------------|
| `feat`     | 새로운 기능 추가                          | `feat: add user registration form`                |
| `fix`      | 버그 수정                                 | `fix: resolve crash on login page`                |
| `docs`     | 문서 수정 (README 등)                     | `docs: update README with setup instructions`     |
| `style`    | 코드 포맷팅 (기능 변화 없음)              | `style: reformat code with Prettier`              |
| `refactor` | 코드 리팩토링 (기능 변화 없음)            | `refactor: simplify conditional logic in auth flow` |
| `perf`     | 성능 개선                                 | `perf: optimize image loading time on homepage`   |
| `test`     | 테스트 코드 추가/수정                     | `test: add unit tests for utils.js`               |
| `build`    | 빌드 시스템 관련 변경 (예: 의존성, 도구) | `build: update dependencies to latest versions`   |
| `chore`    | 기타 변경사항 (빌드 제외 설정 등)         | `chore: update .gitignore to exclude .env files`  |
<br>

## 브랜치 전략
- 현재 프로젝트의 경우 main과 feature 브랜치만 사용

| 브랜치        | 설명                                                                 |
|------------|----------------------------------------------------------------------|
| main       | 제품으로 출시할 수 있는 최종 버전의 코드가 있는 브랜치 (배포용)        |
| develop    | 다음 출시 버전을 개발하는 브랜치 (기능 통합 및 테스트용)             |
| Jira 업무 ID | 새로운 기능 개발을 위한 브랜치 (보통 develop에서 분기)               |
| hotfix     | main에서 분기하여 긴급하게 수정하는 브랜치 (배포 중 버그 등)          |
<br>

## add와 implemnt의 차이점
| 항목        | `add`                                      | `implement`                                      |
|-------------|--------------------------------------------|--------------------------------------------------|
| 의미  | "새로 추가했다"                             | "구현했다" 또는 "작동하도록 만들었다"              |
| 초점    | 무엇을 추가했는가에 초점                  | 기능이나 로직을 구현한 것에 초점                  |
| 사용 시점| 파일, 폴더, 버튼, 설정 등 물리적 요소 추가 | 함수, 알고리즘, 로직, 동작 기능 구현              |
| 예시 상황| 새로운 라우터 파일 추가                    | 로그인 기능의 로직을 실제로 작동하게 구현         |
<br>

## modify와 fix와 correct의 차이점
| 단어      | 의미                           | 커밋 타입과의 관계        | 주로 쓰이는 상황                         |
|-----------|--------------------------------|---------------------------|------------------------------------------|
| `modify`  | 기존 코드를 변경               | 보통 `chore` 또는 `refactor` | 기능에 변화 없이 코드 수정할 때         |
| `fix`     | 버그 또는 문제를 수정          | `fix` (표준 커밋 타입)     | 오작동하는 기능이나 버그를 고칠 때      |
| `correct` | 잘못된 부분을 바로잡음         | `fix`나 `chore`로 처리 가능 | 문법 오류, 오타, 논리 실수 등 정정      |


