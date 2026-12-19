package com.ypemc.messagesotpenhance;

/**
 * Additional grammar resources, in host search order. All branches have exactly one
 * capture. Keep connectors short and explicit. A generic number or bare "code" is
 * deliberately insufficient. See NOTICE.md for the multilingual glossary source.
 */
final class Languages {
    private Languages() {}

    static final String SPACE = "[\\s\\p{Zs}\\u200b\\u200e\\u200f\\u2060]{0,6}+";
    private static final String OPEN = "[「『【〔〖（(\\[“\"']?";
    static final String CLOSE = "[」』】〕〗）)\\]”\"']?";
    private static final String SEP = "[:：=﹕\\-–—]?";
    // Messages removes ASCII spaces and dashes itself. Keep decimal scripts as written.
    static final String END = "(?![\\p{Nd}A-Za-z]|[-./:]\\p{Nd}| \\p{Nd}{3}|[年月日元秒]|分钟|分鐘|小时|小時)";
    static final String NUMBER = "(\\p{Nd}{3}[- ]\\p{Nd}{3}|\\p{Nd}{4,8})" + END;
    static final String BEFORE = "(?<![\\p{Nd}A-Za-z])(?<!\\p{Nd}[-./: ])";
    static final String LABEL_END = CLOSE + SPACE;
    static final String LEAD = SEP + SPACE + OPEN + SPACE;
    static final String VALUE = LEAD + NUMBER;

    // Chinese terms include selected 2FHey CC0 keywords plus local banking and login wording.
    private static final String ZH = "(?<!发票)(?<!發票)(?<![/=?&])(?:" + TwoFHeyData.CHINESE
            + "|校驗碼|动态密码|動態密碼|動態碼|验证密码|驗證密碼|一次性密[码碼]|一次性口令|动态口令|動態口令|认证码|認證碼|"
            + "登录码|登入碼|登錄碼|短信确认码|簡訊確認碼|安全确认码|安全確認碼)";
    private static final String ZH_PREFIX = "(?:[（(](?i:otp)[）)])?(?:是|为|為|即是|就是|如下)?";
    private static final String ZH_PURPOSE = "(?:手机|手機|短信|簡訊|登录|登陆|登入|登錄|注册|註冊|身份|安全|支付|交易)";
    private static final String BRAND = "[A-Za-z\\u3400-\\u9fff]{1,16}";
    private static final String ZH_LINK = "(?:为|為|是|即是)" + SPACE
            + "(?:您|你|本次|此次)?的?(?:本次|此次)?" + SPACE
            + "(?:[A-Za-z][A-Za-z0-9._-]{0,19}" + SPACE + "|"
            + "(?:提交|申请|办理)【" + BRAND + "】(?:业务|服务)的)?";

    private static final String EAST_ASIA = "(?:認証コード|確認コード|検証コード|セキュリティコード|"
            + "ワンタイムパスワード|ワンタイムコード|인증\\s{0,2}(?:번호|코드)|확인\\s{0,2}코드|일회용 비밀번호)";
    private static final String WORDS = "(?iu)(?<![\\p{L}\\p{Nd}/=?&])(?:"
            + TwoFHeyData.ENGLISH + "|" + TwoFHeyData.GERMAN + "|" + TwoFHeyData.FRENCH + "|"
            + TwoFHeyData.SPANISH + "|" + TwoFHeyData.PORTUGUESE + "|" + TwoFHeyData.HEBREW
            + "|one[- ]time (?:password|code|passcode)|otp"
            + "|(?:bestatigungs|anmelde|einmal)[- ]?code"
            + "|code (?:de (?:verification|securite|connexion)|d['’]authentification)"
            + "|codice di (?:verifica|sicurezza|conferma|accesso)"
            + "|код (?:подтверждения|проверки|входа|для входа|безопасности)|одноразовый пароль|проверочный код"
            + "|doğrulama kodu(?:nuz)?|güvenlik kodu(?:nuz)?|tek kullanımlık şifre(?:niz)?"
            + "|mã (?:xác thực|xác minh|otp)|k[oô]de verifikasi|kod pengesahan"
            + "|รหัสยืนยัน|รหัสยืนยันตัวตน|รหัสผ่านครั้งเดียว|सत्यापन कोड"
            + "|رمز (?:التحقق|التأكيد|الدخول|المصادقة)|كود التحقق"
            + "|סיסמה חד[ ־-]פעמית)";
    private static final String WORD_JOIN = "(?:is|ist|lautet|est|es|é|è|e|adalah|là|คือ|है|هو|הוא|הינו)?";

    // The original Swift fallback scans arbitrary tokens. Here an explicit anchor is
    // required so that order numbers, URLs, and opt-out footers don't become buttons.
    private static final String MIXED = "(?!(?i:stop2end|end2end))"
            + "(?=[a-zA-Z0-9]{4,10}(?![a-zA-Z0-9]))(?=[a-zA-Z]*[0-9])(?=[0-9]*[a-zA-Z])"
            + "([a-zA-Z0-9]{4,10})" + END;

    static String[] patterns() {
        return new String[] {
                TwoFHeyData.SERVICE_DBS,
                TwoFHeyData.SERVICE_IDCAT + END,
                "(?<![A-Za-z0-9/])G-([0-9]{5,8})(?=$|\\s+(?:is |是|为|為))",
                ZH + LABEL_END + ZH_PREFIX + SPACE + VALUE,
                BEFORE + NUMBER + CLOSE + SPACE + ZH_LINK + ZH_PURPOSE + "?" + ZH,
                BEFORE + NUMBER + SPACE + "(?:[（(]" + SPACE + ZH_PURPOSE + "?" + ZH
                        + "|[（(][\\u3400-\\u9fff]{0,8}账号安全验证"
                        + "|[）)]" + SPACE + "您的" + BRAND + "(?:号|账号|帳號)" + ZH
                        + "|短信登录验证码|[，,]短信验证码(?=\\p{Nd}{1,2}分钟))",
                EAST_ASIA + LABEL_END + "(?:は|が|은|는)?" + SPACE + VALUE,
                WORDS + LABEL_END + "(?:anda|của bạn|ของคุณ|الخاص بك|שלך)?" + SPACE + WORD_JOIN + SPACE + VALUE,
                "(?:" + ZH + LABEL_END + ZH_PREFIX + "|" + WORDS + LABEL_END + WORD_JOIN + ")"
                        + SPACE + LEAD + MIXED,
                BEFORE + NUMBER + CLOSE + SPACE
                        + "(?iu)(?:ist (?:ihr|dein)|est votre|es (?:tu|su)|é (?:o )?seu|è il tuo|"
                        + "ваш|là|adalah|הוא)" + SPACE + WORDS
        };
    }
}
