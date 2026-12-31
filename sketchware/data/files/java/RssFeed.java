package com.my.dial;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Reads RSS 2.0 (with the iTunes tags most podcasts carry) and Atom feeds: the show, and each episode that has an
 * audio file. Ported from the original's RssParser. Plain Java, so it can be tested off the phone.
 */
final class RssFeed {
    static final String ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd";
    static final String ATOM = "http://www.w3.org/2005/Atom";

    static final class Episode {
        String title = "", audio = "", image, description;
        long published;          // 0 when the feed gives no date
        int seconds;             // 0 when not said
    }

    String url = "", title = "", author = "", image, description;
    final List<Episode> episodes = new ArrayList<Episode>();

    static RssFeed parse(byte[] xml, String feedUrl) throws Exception {
        int from = 0;
        // a BOM or blank lines before the declaration make the parser refuse the file
        if (xml.length > 3 && (xml[0] & 0xFF) == 0xEF && (xml[1] & 0xFF) == 0xBB && (xml[2] & 0xFF) == 0xBF) from = 3;
        while (from < xml.length && (xml[from] == ' ' || xml[from] == '\n' || xml[from] == '\r' || xml[from] == '\t')) from++;
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Throwable ignored) { }
        try { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Throwable ignored) { }
        try { f.setExpandEntityReferences(false); } catch (Throwable ignored) { }
        Element root = f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(xml, from, xml.length - from))).getDocumentElement();
        RssFeed show = new RssFeed();
        show.url = feedUrl;
        String kind = local(root);
        if ("rss".equals(kind)) rss(show, root);
        else if ("feed".equals(kind)) atom(show, root);
        else throw new Exception("not a feed");
        if (show.title.length() == 0) show.title = feedUrl;
        Collections.sort(show.episodes, new Comparator<Episode>() {
            @Override public int compare(Episode a, Episode b) {
                return a.published > b.published ? -1 : (a.published < b.published ? 1 : 0);
            }
        });
        return show;
    }

    private static void rss(RssFeed show, Element root) throws Exception {
        Element ch = child(root, "channel", null);
        if (ch == null) throw new Exception("not a feed");
        show.title = str(text(child(ch, "title", null)));
        show.author = str(text(child(ch, "author", ITUNES)));
        Element img = child(ch, "image", ITUNES);
        String art = img == null ? null : blank(img.getAttribute("href"));
        if (art == null) {
            Element plainImg = child(ch, "image", null);
            if (plainImg != null) art = text(child(plainImg, "url", null));
        }
        show.image = art == null ? null : secure(absolute(art, show.url));
        Element sum = child(ch, "summary", ITUNES);
        show.description = plain(text(sum != null ? sum : child(ch, "description", null)));
        List<Element> items = children(ch, "item", null);
        for (int i = 0; i < items.size(); i++) {
            Element it = items.get(i);
            Element enc = child(it, "enclosure", null);
            String audio = enc == null ? null : blank(enc.getAttribute("url"));
            String title = text(child(it, "title", null));
            if (audio == null || title == null) continue;
            if (enc.getAttribute("type").startsWith("image/")) continue;
            Episode e = new Episode();
            e.title = title;
            e.audio = secure(absolute(audio, show.url));
            e.published = date(text(child(it, "pubDate", null)));
            e.seconds = duration(text(child(it, "duration", ITUNES)));
            Element d = child(it, "summary", ITUNES);
            e.description = plain(text(d != null ? d : child(it, "description", null)));
            Element ei = child(it, "image", ITUNES);
            String a = ei == null ? null : blank(ei.getAttribute("href"));
            e.image = a == null ? show.image : secure(absolute(a, show.url));
            show.episodes.add(e);
        }
    }

    private static void atom(RssFeed show, Element root) {
        show.title = str(text(child(root, "title", null)));
        Element au = child(root, "author", null);
        show.author = au == null ? "" : str(text(child(au, "name", null)));
        String art = text(child(root, "logo", null));
        if (art == null) art = text(child(root, "icon", null));
        show.image = art == null ? null : secure(absolute(art, show.url));
        show.description = plain(text(child(root, "subtitle", null)));
        List<Element> entries = children(root, "entry", null);
        for (int i = 0; i < entries.size(); i++) {
            Element en = entries.get(i);
            String audio = null;
            List<Element> links = children(en, "link", null);
            for (int k = 0; k < links.size(); k++) {
                if ("enclosure".equals(links.get(k).getAttribute("rel"))) audio = blank(links.get(k).getAttribute("href"));
            }
            String title = text(child(en, "title", null));
            if (audio == null || title == null) continue;
            Episode e = new Episode();
            e.title = title;
            e.audio = secure(absolute(audio, show.url));
            String when = text(child(en, "published", null));
            e.published = date(when != null ? when : text(child(en, "updated", null)));
            Element s = child(en, "summary", null);
            e.description = plain(text(s != null ? s : child(en, "content", null)));
            e.image = show.image;
            show.episodes.add(e);
        }
    }

    /** "1:02:03", "62:03" or "3723" as seconds; 0 when it is none of those. */
    static int duration(String text) {
        if (text == null) return 0;
        String[] p = text.trim().split(":");
        if (p.length > 3) return 0;
        int total = 0;
        try {
            for (int i = 0; i < p.length; i++) total = total * 60 + (int) Double.parseDouble(p[i].trim());
        } catch (NumberFormatException e) {
            return 0;
        }
        return Math.max(0, total);
    }

    static long date(String text) {
        if (text == null) return 0;
        String[] forms = {"EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss z", "dd MMM yyyy HH:mm:ss Z",
                "EEE, dd MMM yyyy HH:mm Z", "yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd"};
        // +03:00 and Z are written +0300 for the patterns
        String iso = text.trim().replaceAll("Z$", "+0000").replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2");
        for (int i = 0; i < forms.length; i++) {
            try {
                Date d = new SimpleDateFormat(forms[i], Locale.US).parse(i >= 4 ? iso : text.trim());
                if (d != null) return d.getTime();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    /** The address as typed, made a full https one. */
    static String normalize(String typed) {
        String u = typed == null ? "" : typed.trim();
        if (u.startsWith("feed://")) u = u.substring(7);
        if (u.length() == 0) return "";
        if (!u.contains("://")) u = "https://" + u;
        return secure(u);
    }

    /** Android refuses plain http: every address is asked for over https. */
    static String secure(String u) {
        return u != null && u.regionMatches(true, 0, "http://", 0, 7) ? "https://" + u.substring(7) : u;
    }

    private static String absolute(String link, String base) {
        try { return new URI(base).resolve(link.trim().replace(" ", "%20")).toString(); }
        catch (Exception e) { return link.trim(); }
    }

    private static String plain(String html) {
        if (html == null) return null;
        return blank(html.replaceAll("<[^>]+>", " ").replace("&nbsp;", " ").replace("&amp;", "&")
                .replaceAll("\\s+", " "));
    }

    private static String local(Element e) {
        String n = e.getLocalName();
        if (n != null) return n;
        n = e.getNodeName();
        return n.substring(n.indexOf(':') + 1);
    }

    private static List<Element> children(Element of, String name, String ns) {
        List<Element> out = new ArrayList<Element>();
        NodeList nodes = of.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if (!name.equals(local(e))) continue;
            String own = e.getNamespaceURI();
            if (ns == null ? own != null && own.length() > 0 && !ATOM.equals(own) : !ns.equals(own)) continue;
            out.add(e);
        }
        return out;
    }

    private static Element child(Element of, String name, String ns) {
        List<Element> all = children(of, name, ns);
        return all.isEmpty() ? null : all.get(0);
    }

    private static String text(Element e) { return e == null ? null : blank(e.getTextContent()); }
    private static String blank(String s) { if (s == null) return null; s = s.trim(); return s.length() == 0 ? null : s; }
    private static String str(String s) { return s == null ? "" : s; }
}
