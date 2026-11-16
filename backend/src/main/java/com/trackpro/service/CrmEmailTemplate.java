package com.trackpro.service;

import com.trackpro.config.ResendProperties;
import org.springframework.stereotype.Component;

@Component
public class CrmEmailTemplate {
    private final ResendProperties properties;

    public CrmEmailTemplate(ResendProperties properties) { this.properties = properties; }

    public String render(String message) {
        String content = escape(message).replace("\n", "<br>");
        return """
                <!doctype html><html><body style="margin:0;background:#f3f7f6;font-family:Arial,sans-serif;color:#173d3a">
                <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="padding:32px 16px;background:#f3f7f6"><tr><td align="center">
                <table role="presentation" width="600" cellspacing="0" cellpadding="0" style="max-width:600px;width:100%%;background:#fff;border:1px solid #dce8e6">
                <tr><td style="padding:22px 28px;background:#0a2a28"><a href="%s"><img src="%s" width="150" alt="Smart Tracker" style="display:block;max-width:150px;height:auto"></a></td></tr>
                <tr><td style="padding:34px 28px;font-size:15px;line-height:1.7">%s</td></tr>
                <tr><td style="padding:20px 28px;border-top:1px solid #e6eeed;font-size:12px;line-height:1.6;color:#6b817f">Smart Tracker Telematics<br><a href="%s" style="color:#f97316;text-decoration:none">%s</a></td></tr>
                </table></td></tr></table></body></html>
                """.formatted(properties.brandWebsiteUrl(), properties.brandLogoUrl(), content,
                properties.brandWebsiteUrl(), properties.brandWebsiteUrl());
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
