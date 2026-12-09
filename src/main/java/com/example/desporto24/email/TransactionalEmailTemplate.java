package com.example.desporto24.email;

public final class TransactionalEmailTemplate {

    private TransactionalEmailTemplate() {
    }

    public static String render(
            String titlePt, String messagePt, String titleEn, String messageEn,
            String actionLabel, String actionUrl, String footerPt, String footerEn) {
        return """
                <!doctype html>
                <html lang="pt">
                <head>
                  <meta charset="UTF-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1.0">
                  <title>Jynlo</title>
                </head>
                <body style="margin:0;padding:0;background-color:#f3f6fa">
                  <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" style="background-color:#f3f6fa">
                    <tr><td align="center" style="padding:24px 12px">
                      <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" style="max-width:560px;background-color:#ffffff;border-radius:12px">
                        <tr><td style="padding:24px;font-family:Arial,Helvetica,sans-serif;color:#102033">
                          <p style="font-size:16px;line-height:1.6;font-weight:bold;color:#102033">Jynlo</p>
                          <h1 style="font-size:24px;line-height:1.3;color:#102033">%s</h1>
                          <p style="font-size:16px;line-height:1.6;color:#102033">%s</p>
                          <h2 lang="en" style="font-size:20px;line-height:1.3;color:#102033">%s</h2>
                          <p lang="en" style="font-size:16px;line-height:1.6;color:#102033">%s</p>
                          <p style="font-size:16px;line-height:1.6"><a href="%s" style="display:inline-block;padding:14px 20px;background-color:#124d72;color:#ffffff;text-decoration:none;border-radius:8px">%s</a></p>
                          <p style="font-size:14px;line-height:1.6;color:#102033">%s</p>
                          <p lang="en" style="font-size:14px;line-height:1.6;color:#102033">%s</p>
                        </td></tr>
                      </table>
                    </td></tr>
                  </table>
                </body></html>
                """.formatted(
                escape(titlePt), escape(messagePt), escape(titleEn), escape(messageEn),
                escape(actionUrl), escape(actionLabel), escape(footerPt), escape(footerEn));
    }

    /** One text in the three languages the apps ship. */
    public record Text(String pt, String en, String es) {
        public Text {
            pt = pt == null ? "" : pt;
            en = en == null ? pt : en;
            es = es == null ? en : es;
        }
    }

    /** The recipient's saved language: "en" or "es"; anything else (or unknown) keeps the Portuguese + English email. */
    public static String languageOf(String language) {
        return "en".equals(language) || "es".equals(language) ? language : "pt";
    }

    /** Subject in the recipient's language; Portuguese recipients (and unknown) keep the bilingual subject. */
    public static String subject(String language, Text subject) {
        return switch (languageOf(language)) {
            case "en" -> subject.en() + " — Jynlo";
            case "es" -> subject.es() + " — Jynlo";
            default -> subject.pt() + " | " + subject.en() + " — Jynlo";
        };
    }

    /**
     * Email in the recipient's language. English and Spanish recipients get only their language;
     * Portuguese recipients (and anyone whose language is unknown) keep Portuguese with English below.
     */
    public static String render(String language, Text title, Text message, Text action, String actionUrl, Text footer) {
        String lang = languageOf(language);
        if ("pt".equals(lang)) {
            return render(title.pt(), message.pt(), title.en(), message.en(),
                    action.pt() + " / " + action.en(), actionUrl, footer.pt(), footer.en());
        }
        String t = "en".equals(lang) ? title.en() : title.es();
        String m = "en".equals(lang) ? message.en() : message.es();
        String a = "en".equals(lang) ? action.en() : action.es();
        String f = "en".equals(lang) ? footer.en() : footer.es();
        return """
                <!doctype html>
                <html lang="%s">
                <head>
                  <meta charset="UTF-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1.0">
                  <title>Jynlo</title>
                </head>
                <body style="margin:0;padding:0;background-color:#f3f6fa">
                  <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" style="background-color:#f3f6fa">
                    <tr><td align="center" style="padding:24px 12px">
                      <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" style="max-width:560px;background-color:#ffffff;border-radius:12px">
                        <tr><td style="padding:24px;font-family:Arial,Helvetica,sans-serif;color:#102033">
                          <p style="font-size:16px;line-height:1.6;font-weight:bold;color:#102033">Jynlo</p>
                          <h1 style="font-size:24px;line-height:1.3;color:#102033">%s</h1>
                          <p style="font-size:16px;line-height:1.6;color:#102033">%s</p>
                          <p style="font-size:16px;line-height:1.6"><a href="%s" style="display:inline-block;padding:14px 20px;background-color:#124d72;color:#ffffff;text-decoration:none;border-radius:8px">%s</a></p>
                          <p style="font-size:14px;line-height:1.6;color:#102033">%s</p>
                        </td></tr>
                      </table>
                    </td></tr>
                  </table>
                </body></html>
                """.formatted(lang, escape(t), escape(m), escape(actionUrl), escape(a), escape(f));
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
