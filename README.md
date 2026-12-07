<div align="center">
  <h1>우리집 주식대장</h1>
  <p><strong>여러 증권사에 흩어진 가족 계좌의 주식 거래를 한 곳에 기록하고<br/>소유주, 증권사, 종목별 보유 현황과 손익을 한눈에 보는 원장</strong></p>
</div>

|                |                                                                              |
|----------------|------------------------------------------------------------------------------|
| **기간**       | 2026.08 – 사용 중                                                            |
| **인원**       | 1인 (기획, 설계, 개발, 배포, 운영)                                           |
| **사용자**     | 가족 4명. 아버지가 거래를 기록하고 관리하시며 가족들이 함께 보유 현황을 봅니다 |
| **사용량**     | 거래 약 40건 기록 |
| **계기**       | 아버지가 매수 중심으로 짠 엑셀 수식이 첫 매도 거래부터 맞지 않게 된 일 |
| **작업 방식**  | 실사용자인 아버지와 계속 대화하며 불편한 점을 듣고 바로 고쳐 배포 |
| **백엔드**     | Kotlin 2.3, Spring Boot 4.1, Spring Data JPA, Querydsl, Flyway               |
| **프론트엔드** | Next.js 16, React 19                                                         |
| **데이터**     | PostgreSQL 17                                                                |
| **인프라**     | 홈 NAS, Docker Compose, Tailscale, GHCR, GitHub Actions                      |
| **외부 연동**  | 네이버 증권 (국내 종목 검색, 국내 시세)                                      |

## 실제 화면

| 대시보드 | 기록하기 | 매수 히스토리 |
|:-:|:-:|:-:|
| <img alt="전체 보유 현황, 종목별 보유 현황과 소유주별 증권사 보유 내역을 보여 주는 대시보드" src="docs/images/dashboard.png" /> | <img alt="매수와 매도 기록을 나란히 입력하는 기록하기 화면" src="docs/images/record.png" /> | <img alt="기간, 소유주, 증권사, 종목으로 거르는 매수 히스토리 화면" src="docs/images/buy-history.png" /> |
| 소유주, 증권사, 종목별 보유 현황과 손익을 한눈에 봐요 | 매수, 매도를 입력하면 금액과 예상 손익을 미리 보여 줘요 | 기간, 소유주, 증권사, 종목으로 지난 거래를 찾아요 |

## 아키텍처

```mermaid
flowchart TB
    subgraph tailnet [Tailscale 망: 외부 공개 없음]
        user([아버지, 가족<br/>PC, 모바일])
        subgraph nas [홈 NAS: Docker Compose]
            frontend[Next.js BFF]
            backend[Spring Boot API]
            database[(PostgreSQL 17)]
        end
    end

    naver[네이버 증권]
    actions[GitHub Actions]
    ghcr[GHCR]

    user --> frontend
    frontend -->|API 호출| backend
    backend --> database
    backend -->|종목 검색, 시세| naver
    actions -->|이미지 빌드, 서명| ghcr
    ghcr -.->|이미지 pull| nas
```

## 과거 거래를 고치면 이후 거래의 평균 단가와 손익이 틀어지는 문제 해결

아버지는 가족마다 여러 증권사에 흩어진 계좌를 한눈에 보려고 엑셀 수식으로 관리하셨습니다.  
그동안 추가 매수만 해 와서 수식이 매수 중심으로 짜여 있었는데, 처음 매도를 넣자 기존 수식을 쓸 수 없었고 매도한 행에 실현 손익을 보여 드리기도 어려웠습니다.  
키를 잘못 눌러 수식이 깨지지 않게 시트를 잠갔다 풀었다 하는 일도 번거로웠습니다.  
가족들도 자기 계좌 현황을 보고 싶어 했지만 아버지의 엑셀 파일을 열어 봐야 해서 쉽지 않았습니다.  
그래서 **소유주, 증권사, 종목별 보유 현황을 한눈에 보고 어느 시점의 거래든 추가, 수정, 삭제할 수 있는 원장**을 웹으로 만들었습니다.  
만드는 내내 실제로 쓰시는 아버지와 계속 대화하며 부족한 점을 그때그때 듣고 바로 고쳐 배포했고, 증권사별 보기, 삭제 전 확인, 장전과 장후 시세 반영, 증권사 앱과 같은 손익 색, 모바일 화면이 그렇게 더해졌습니다.

증권사에서 거래 내역을 받아 오면 고칠 일이 없는 불변 원장이 되지만, 모든 증권사가 API를 지원하지 않고 비밀 키가 유출되면 가족 자산이 피해를 볼 수 있어 직접 입력하는 방식을 골랐습니다.  
직접 입력하면 잘못 넣은 거래를 나중에 고칠 수 있어야 하고, 과거 거래 하나를 고치면 **그 뒤의 모든 거래의 평균 단가와 손익이 바뀌어야** 합니다.  
그래서 거래마다 "이 거래를 반영한 직후의 보유 수량과 매입 원가"를 스냅샷으로 남기고, 거래가 바뀌면 그 시점부터 다시 계산(replay)합니다.

1. 거래가 추가, 수정, 삭제된 시점 t를 찾습니다.
2. 영향받는 종목에 종목 코드 순으로 비관적 락을 겁니다.
3. t보다 앞선 마지막 거래의 스냅샷을 시작값으로 삼습니다.
4. t부터의 거래를 시간순(같은 시각이면 거래 ID 오름차순)으로 다시 적용하며 보유 수량, 매입 원가 스냅샷과 매도의 실현 손익을 갱신합니다.
5. 영향받은 포지션(소유주-증권사-종목 묶음)만 대시보드에 반영합니다.

**예시** (숫자는 설명용, 가중평균원가법)

| 일시 | 거래 | 반영 후 보유 수량 | 반영 후 매입 원가 | 실현 손익 |
|---|---|--:|--:|--:|
| 08-01 | 매수 10주 × 50,000 | 10 | 500,000 | |
| 08-10 | 매도 5주 × 70,000 | 5 | 250,000 | 100,000 |

여기에 빠뜨린 **08-03 매수 10주 × 40,000**을 뒤늦게 입력하면, 08-01 스냅샷에서 출발해 08-03 이후만 다시 계산합니다.

| 일시 | 거래 | 반영 후 보유 수량 | 반영 후 매입 원가 | 실현 손익 |
|---|---|--:|--:|--:|
| 08-01 | 매수 10주 × 50,000 | 10 | 500,000 | |
| **08-03** | **매수 10주 × 40,000** | **20** | **900,000** | |
| 08-10 | 매도 5주 × 70,000 | **15** | **675,000** | **125,000** |

- 직전 상태는 바로 앞 거래의 스냅샷만 읽으면 되므로 처음부터 모든 거래를 다시 더할 필요가 없습니다.
- 보유 수량보다 많이 파는 거래가 생기면 replay 중에 막습니다.
- 두 replay가 겹치면 한쪽이 다른 쪽의 결과를 덮으므로 종목 단위로 락을 걸고, 교착을 막기 위해 종목 코드 순서대로 락을 겁니다.

관련 코드

- [TradeService.kt](backend/src/main/kotlin/kr/byeongmin/stockdaejang/domain/trade/service/TradeService.kt)
- [TradeType.kt](backend/src/main/kotlin/kr/byeongmin/stockdaejang/domain/trade/types/TradeType.kt)
- [PositionSnapshot.kt](backend/src/main/kotlin/kr/byeongmin/stockdaejang/domain/trade/dto/PositionSnapshot.kt)

## 설계 결정 기록

"X를 하려 했지만 Y 때문에 Z로 정한" 기록입니다. 링크가 있는 항목은 누르면 자세한 기록을 보실 수 있습니다.

- 증권사 API로 거래를 받아 불변 원장을 만들려 했지만 API를 지원하지 않는 증권사가 있고 키가 유출되면 피해가 커서 직접 입력과 replay로 결정
- [처음엔 Codex로 Next.js 화면만 만들어 DB를 바로 붙였지만 읽기 어려운 프론트 코드를 거의 그대로 승인해 버그를 놓치고 화면이 DB 책임까지 떠안아, 백엔드를 분리하고 계산 로직은 직접 검증하기로 결정](https://github.com/byeongminbae/stock-daejang/issues/2)
- [마이그레이션 SQL을 손으로 관리하려 했지만 버전을 추적하기 어려워 Flyway로 결정](https://github.com/byeongminbae/stock-daejang/issues/2)
- [처음 만든 대시보드는 열 때마다 모든 거래를 집계했는데 매도가 평균 단가와 매입액에 반영되지 않는 버그가 나고 요청마다 전체를 다시 계산하는 비효율도 있어, 소유주, 증권사, 종목별 수량과 총매수금액을 테이블에 저장해 두기로 결정](https://github.com/byeongminbae/stock-daejang/commit/353f4c0)
- [replay를 락 없이 돌리려 했지만 동시에 들어온 replay가 서로의 결과를 덮어써 종목 단위 비관적 락으로 결정](backend/src/main/kotlin/kr/byeongmin/stockdaejang/domain/trade/service/TradeService.kt)

## 배포

가족의 실제 자산 정보를 다루고 쓰는 사람도 가족뿐이라 외부에 공개할 이유가 없었습니다.  
그래서 집에 있는 NAS에서 Docker Compose로 돌리고 Tailscale 망 안에서만 접속하게 했습니다.

1. `main`에 푸시하면 GitHub Actions가 backend, frontend 이미지를 빌드해 GHCR에 푸시합니다.
2. 푸시한 이미지는 cosign으로 서명합니다.
3. NAS에서 Docker Compose로 이미지를 받아 실행합니다.
4. DB, 백엔드, 프론트 순으로 앞 컨테이너가 헬스 체크를 통과해야 다음 컨테이너가 뜹니다.

로컬에서는 `.env`에 `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_PORT`, `BACKEND_PORT`, `FRONTEND_PORT`를 채운 뒤 실행합니다.

```bash
# GHCR 이미지로 실행
docker compose up -d

# 로컬에서 빌드해 실행
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
```
