package ph.taduwa.app;

import java.net.URI;
import java.util.Locale;

/** Credentials live only for this session. Never log either input or parser errors. */
final class StreamEndpoint {
    static final String[] NAMES = {"YouTube", "TikTok LIVE", "Twitch", "Facebook Live", "Restream"};
    static final String[] GUIDES = {
            "https://studio.youtube.com/",
            "https://livecenter.tiktok.com/activity/obs_onboarding",
            "https://dashboard.twitch.tv/settings/stream",
            "https://www.facebook.com/live/producer/",
            "https://support.restream.io/en/articles/8523770-encrypt-your-stream-with-rtmps"};
    private static final String[][] HOSTS = {
            {"a.rtmps.youtube.com", "b.rtmps.youtube.com"},
            {"tiktok.com", "tiktokv.com", "tiktokcdn.com"},
            {"contribute.live-video.net", "live.twitch.tv"},
            {"live-api-s.facebook.com", "live-api.facebook.com"},
            {"restream.io"}};
    final String host;
    final String url;
    private StreamEndpoint(String host, String url) { this.host = host; this.url = url; }

    static StreamEndpoint create(int platform, String server, String key) {
        try {
            URI uri = URI.create(server.trim());
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            boolean allowed = false;
            for (String domain : HOSTS[platform]) {
                if (host.equals(domain) || host.endsWith("." + domain)) allowed = true;
            }
            String path = uri.getRawPath();
            if (!allowed || !"rtmps".equals(uri.getScheme()) || uri.getUserInfo() != null
                    || uri.getRawQuery() != null || uri.getFragment() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !path.matches("/[a-zA-Z0-9_.-]+(/[a-zA-Z0-9_.-]+)*/?")
                    || path.contains("..") || key.isEmpty() || key.length() > 4096
                    || key.startsWith("/") || key.contains("://") || key.indexOf('#') >= 0
                    || key.contains("..") || !key.matches("[!-" + (char) 126 + "]+")) throw new IllegalArgumentException();
            String endpoint = server.trim() + (path.endsWith("/") ? "" : "/") + key;
            URI.create(endpoint);
            return new StreamEndpoint(host, endpoint);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Check the selected service, secure server URL and stream key.");
        }
    }
}
