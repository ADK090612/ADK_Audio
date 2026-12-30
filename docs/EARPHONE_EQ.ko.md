# 이어폰·헤드폰 자동 EQ 데이터

2026-12-30 기준 **114기종·145조건**을 포함한다. 기존 대비 일반형 버즈와 타사 이어폰 35기종을 추가했다. 앱은 네트워크 다운로드 없이 내장된 카탈로그를 사용한다.

## 출처와 이용 조건

모든 내장 EQ 프로필은 [OPRA — Open Profiles for Revealing Audio](https://github.com/opra-project/OPRA)의 고정 리비전 `65bd1a0bb05c81f56f26cece3bb63324c730a5f5`에서 선택했다. OPRA는 제조사·제품·EQ 데이터를 **CC BY-SA 4.0**으로 배포하며 상업적 이용을 명시적으로 허용한다. OPRA의 코드에 적용되는 MIT 라이선스를 측정 데이터의 라이선스로 대신 사용하지 않는다.

Copyright (c) 2024 The OPRA Contributors. 선택한 원본 EQ, 제품명, 제작자·측정 출처는 `app/src/main/assets/earphone_eq/opra_profiles.json`에 보존한다. 프로필별 고정 원본 URL과 SHA-256은 [EARPHONE_SOURCES.csv](EARPHONE_SOURCES.csv)에 있다. SHA-256은 각 원본 EQ 객체의 키를 정렬하고 공백을 생략한 UTF-8 JSON을 기준으로 한다. 전체 원본 배포 파일의 해시도 매니페스트에 보존한다.

이 앱에 포함된 원본 및 변환 EQ 데이터는 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)으로 제공한다. 출처 표시, 변경 사실 표시, 변환 데이터의 동일 조건 공유를 유지해야 한다. 라이선스 전문과 OPRA가 제공한 제3자 고지는 APK의 `assets/earphone_eq/OPRA_LICENSE.md`, `OPRA_THIRD_PARTY_LICENSES.md`에 포함했다. OPRA 로고는 프로젝트가 요청하는 출처 표시에 사용했다. 제작자 AutoEQ와 원측정자 이름은 선택한 프로필에 표시하고, OPRA 로고·간단한 소개·저장소 링크는 선택창과 설정에 표시한다. 데이터 이용에 관한 권리·면책 범위는 동봉한 라이선스를 따른다.

AutoEq 저장소의 코드 라이선스만으로 개별 측정 파일과 모든 결과의 상업적 재배포를 허용한다고 해석하지 않는다. [AutoEq의 안내](https://github.com/jaakkopasanen/AutoEq/wiki/)와 구분하여, 현재 내장 카탈로그에는 OPRA가 명시한 데이터 라이선스를 적용한 EQ 프로필만 포함했다. 이전 원측정 CSV와 비상업용 측정값은 현재 앱 및 생성 도구의 입력에서 제외했다.

## 변환과 제한

내장값은 원시 주파수 응답 측정값이 아니라 **OPRA의 파라메트릭 EQ를 10밴드에 맞게 근사한 보정값**이다. 모든 프로필이 특정 Harman 타깃의 원측정 편차라는 표시는 제거했다. 앱에는 `OPRA EQ`로 표시한다. 원본 필터가 지닌 세부 곡선과 위상, 좁은 공진 보정은 이 근사에 보존되지 않는다.

`tools/earphone_catalog.py`는 표준 라이브러리만 사용하며 다음 순서로 고정 데이터를 변환한다.

1. 48 kHz의 RBJ peak/dip·low shelf·high shelf 필터 응답을 합산한다. OPRA의 Q는 각 필터의 Q로 사용한다. 필터 수식은 [W3C Audio EQ Cookbook](https://www.w3.org/TR/audio-eq-cookbook/)의 Q 정의를 따른다.
2. 31.25, 62.5, 125, 250, 500, 1000, 2000, 4000, 8000 Hz 중심의 옥타브 구간에서 로그 간격 257개 점의 dB 평균을 계산한다. 8 kHz 구간은 8 kHz에서 끝낸다.
3. 0.1 dB 단위로 반올림한 보정값을 `OpraEarphones.kt`에 생성한다. 기존 앱의 제한인 저·중역 −9~+6 dB, 8 kHz −3~+3 dB, 16 kHz 0 dB를 그대로 적용한다.
4. 원본 `gain_db`는 광대역 프리앰프이므로 밴드값에 더하지 않는다. 앱이 제한 및 사용자 편집 후의 최대 부스트를 기준으로 기존 자동 게인과 1.5 dB 여유를 계산한다.

재생 엔진, 시스템 효과, 공간 음향 계산과 출력 라우팅은 변경하지 않는다. 데이터 교체로 자동 EQ 기본 밴드값은 달라지며, 저장한 프리셋의 절대 밴드값과 개별 편집값은 보존한다. 실제 귀·이어팁·착용·펌웨어·볼륨에 따른 차이는 남는다. 실기기 음향 응답이나 청감 시험을 수행했다는 의미는 아니다.

- 재생성: `python tools/earphone_catalog.py`
- 동기화 검증: `python tools/earphone_catalog.py --check`
- 필터·모드·출처 회귀 검증: `python tools/test_earphone_catalog.py -v`

## 모델·모드와 기존 데이터 호환

일반형 Galaxy Buds·Buds+·Buds2는 기존 식별자를 유지하면서 OPRA 프로필로 교체했다. Buds Live와 Buds3 일반형을 추가했다. Buds3 일반형은 ANC ON/OFF를 구분하고 Buds2 Pro에는 ANC ON/OFF/AMBIENT를 추가했다. 원본에 모드가 없으면 `UNSPECIFIED`로 표시하며, 다른 모드값을 복제하거나 블루투스 별칭으로 세대·모드를 자동 확정하지 않는다.

Galaxy Buds3 Pro와 Soundcore Liberty 4 Pro의 대체 프로필에는 ANC 조건이 명시되지 않아 `UNSPECIFIED`만 제공한다. Galaxy Buds4·Buds4 Pro는 조사한 상업적 이용 허용 출처에서 대체 프로필을 확인하지 못해 자동 EQ 카탈로그에 넣지 않았다. 이름만 등록하는 기능은 계속 사용할 수 있다.

따라서 기존 `galaxy-buds3-pro/ON`, `galaxy-buds3-pro/OFF`, `galaxy-buds4-pro/ON`, `liberty-4-pro/ON`은 종료했다. DB 7→8 마이그레이션은 해당 저장 EQ의 `curveId`만 해제하여 이름·10개 절대 밴드·자동 게인·프리앰프를 보존한다. 기기 프로필에 등록된 이름은 `custom:` 이름 등록으로 보존한다. 같은 처리를 구버전 JSON 백업 가져오기에도 적용한다. 원시 측정 보정값을 사용자 데이터로 새로 만들어 저장하지 않는다.

이 네 조건의 출력별 자동 바인딩은 DataStore 마이그레이션으로 저장소에서 해제되며, 다른 ANC 모드나 다른 세대로 자동 대체하지 않는다. 기존 출력별 바인딩은 전체 밴드 스냅샷을 저장하지 않았으므로 종료한 기준값을 새 앱에서 복원할 수 없다. 필요한 경우 사용자가 새 프로필을 명시적으로 선택한다. 그 외 104개 기존 모델·모드 식별자와 개인 편집값, EQ 프리셋의 절대 밴드 스냅샷은 유지한다. 그 밖의 프로필·공간 음향·기기 연결 설정은 변경하지 않는다.

## 전체 지원 목록

`UNSPECIFIED`는 원본 모드 미기재를 뜻하며, ANC 꺼짐을 뜻하지 않는다. 아래 목록의 이름은 제품 식별 목적이다.

| 제조사 | 모델 | 조건 |
|---|---|---|
| 1MORE | Aero | ON, OFF, AMBIENT |
| 7Hz | Salnotes Zero 2 | UNSPECIFIED |
| AKG | K361 | UNSPECIFIED |
| AKG | K371 | UNSPECIFIED |
| Apple | AirPods 2 | UNSPECIFIED |
| Apple | AirPods 3 | UNSPECIFIED |
| Apple | AirPods 4 | UNSPECIFIED |
| Apple | AirPods Max | UNSPECIFIED |
| Apple | AirPods Pro (1) | UNSPECIFIED |
| Apple | AirPods Pro 2 | UNSPECIFIED |
| Audio-Technica | ATH-M50x | UNSPECIFIED |
| Beats | Studio3 Wireless | UNSPECIFIED |
| Beyerdynamic | DT 770 Pro | UNSPECIFIED |
| Beyerdynamic | DT 990 Pro | UNSPECIFIED |
| Bose | Noise Cancelling Headphones 700 | UNSPECIFIED |
| Bose | QuietComfort 25 | UNSPECIFIED |
| Bose | QuietComfort 45 | UNSPECIFIED |
| Bose | QuietComfort Earbuds II | UNSPECIFIED |
| Bowers & Wilkins | Pi7 S2 | ON, OFF |
| Bowers & Wilkins | Px7 S2 | UNSPECIFIED |
| Bowers & Wilkins | Px7 S2e | UNSPECIFIED |
| Bowers & Wilkins | Px8 | UNSPECIFIED |
| CMF by Nothing | Buds 2 Plus | ON, OFF |
| CMF by Nothing | Buds Pro 2 | UNSPECIFIED |
| Creative | Aurvana Ace 2 | ON, OFF, AMBIENT |
| EarFun | Air Pro 4 | ON, OFF |
| Etymotic | ER2XR | UNSPECIFIED |
| Fairphone | Fairbuds | ON, OFF |
| Focal | Bathys | UNSPECIFIED |
| Google | Pixel Buds A-Series | UNSPECIFIED |
| Google | Pixel Buds Pro | UNSPECIFIED |
| Google | Pixel Buds Pro 2 | UNSPECIFIED |
| HIFIMAN | Edition XS | UNSPECIFIED |
| HIFIMAN | Sundara Closed-Back | UNSPECIFIED |
| Huawei | FreeBuds Pro 4 | ON, OFF |
| HyperX | Cloud II | UNSPECIFIED |
| JBL | Free X | UNSPECIFIED |
| JBL | Live Pro 2 TWS | UNSPECIFIED |
| JBL | Tune Flex | UNSPECIFIED |
| Jabra | Elite 10 | UNSPECIFIED |
| Jabra | Elite 10 Gen 2 | UNSPECIFIED |
| Jabra | Elite 8 Active | UNSPECIFIED |
| Jabra | Elite 85t | ON, OFF |
| KZ | Xtra | ON, OFF |
| Meze | 99 Classics | UNSPECIFIED |
| Moondrop | Aria | UNSPECIFIED |
| Moondrop | Aria 2 | UNSPECIFIED |
| Moondrop | Chu 2 | UNSPECIFIED |
| Moondrop | KATO | UNSPECIFIED |
| Moondrop | Moca | ON, OFF |
| Nothing | Ear (2024) | UNSPECIFIED |
| OnePlus | Buds 3 | UNSPECIFIED |
| OnePlus | Buds Pro 2 | UNSPECIFIED |
| QCY | HT05 Melobuds | ON, OFF |
| QCY | Melobuds Pro | ON, OFF |
| Redmi | Buds 6 Pro | ON, OFF, AMBIENT |
| Samsung | Galaxy Buds | UNSPECIFIED |
| Samsung | Galaxy Buds FE | ON |
| Samsung | Galaxy Buds Live | UNSPECIFIED |
| Samsung | Galaxy Buds Pro | UNSPECIFIED |
| Samsung | Galaxy Buds+ | UNSPECIFIED |
| Samsung | Galaxy Buds2 | UNSPECIFIED |
| Samsung | Galaxy Buds2 Pro | UNSPECIFIED, ON, OFF, AMBIENT |
| Samsung | Galaxy Buds3 | ON, OFF |
| Samsung | Galaxy Buds3 Pro | UNSPECIFIED |
| Sennheiser | HD 560S | UNSPECIFIED |
| Sennheiser | HD 600 | UNSPECIFIED |
| Sennheiser | HD 620S | UNSPECIFIED |
| Sennheiser | HD 650 | UNSPECIFIED |
| Sennheiser | HD 660S2 | UNSPECIFIED |
| Sennheiser | HD 6XX | UNSPECIFIED |
| Sennheiser | HD 800 S | UNSPECIFIED |
| Sennheiser | IE 200 | UNSPECIFIED |
| Sennheiser | IE 600 | UNSPECIFIED |
| Sennheiser | MOMENTUM True Wireless 2 | UNSPECIFIED |
| Sennheiser | MOMENTUM True Wireless 3 | ON, OFF |
| Sennheiser | MOMENTUM True Wireless 4 | ON, OFF |
| Sennheiser | Momentum 3 Wireless | UNSPECIFIED |
| Sennheiser | Momentum 4 Wireless | UNSPECIFIED |
| Shure | SE215 | UNSPECIFIED |
| Sony | LinkBuds S | ON, OFF |
| Sony | MDR-7506 | UNSPECIFIED |
| Sony | WF-1000XM3 | UNSPECIFIED |
| Sony | WF-1000XM4 | ON, OFF |
| Sony | WF-1000XM5 | UNSPECIFIED |
| Sony | WF-C500 | UNSPECIFIED |
| Sony | WF-C700N | UNSPECIFIED |
| Sony | WH-1000XM2 | UNSPECIFIED |
| Sony | WH-1000XM3 | UNSPECIFIED |
| Sony | WH-1000XM4 | UNSPECIFIED |
| Sony | WH-1000XM5 | UNSPECIFIED |
| SoundPEATS | Air4 Pro | ON, OFF |
| SoundPeats | Air5 | ON, OFF |
| SoundPeats | Air5 Pro | ON, OFF |
| Soundcore | Liberty 2 Pro | UNSPECIFIED |
| Soundcore | Liberty 3 Pro | UNSPECIFIED |
| Soundcore | Liberty 4 | UNSPECIFIED |
| Soundcore | Liberty 4 NC | UNSPECIFIED |
| Soundcore | Liberty 4 Pro | UNSPECIFIED |
| Soundcore | Liberty 5 | UNSPECIFIED |
| Soundcore | Liberty Air 2 | UNSPECIFIED |
| Soundcore | Life Q30 | ON, OFF |
| Soundcore | Life Q35 | ON, OFF |
| Soundcore | P40i | UNSPECIFIED |
| Soundcore | Space A40 | UNSPECIFIED |
| Soundcore | Space One | UNSPECIFIED |
| Soundcore | Space Q45 | ON |
| Status Audio | Between 3ANC | ON, OFF |
| Tangzu | Wan'er S.G | UNSPECIFIED |
| Truthear | Gate | UNSPECIFIED |
| Truthear | Hexa | UNSPECIFIED |
| Truthear | Nova | UNSPECIFIED |
| Truthear | Zero RED | UNSPECIFIED |
| realme | Buds Air 7 Pro | ON, OFF |
