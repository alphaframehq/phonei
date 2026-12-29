package com.phonei.app;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Plain text with provenance taken from the approved request URL. */
final class ResearchPage {
    static final int PREVIEW_LIMIT = 12000;
    static final int EXCERPT_LIMIT = 2000;

    final String sourceUrl;
    final String title;
    final String text;
    final boolean previewClipped;
    private final List<int[]> controlMarkers;

    ResearchPage(String sourceUrl, String title, String plainText) {
        if (!safeSourceUrl(sourceUrl)) throw new IllegalArgumentException("Invalid source URL");
        this.sourceUrl = sourceUrl;
        StringBuilder safeTitle = new StringBuilder(title.length());
        for (int i=0;i<title.length();) {
            int cp=title.codePointAt(i);
            if (reviewControl(cp) || Character.isISOControl(cp) || Character.isWhitespace(cp))
                safeTitle.append(' ');
            else safeTitle.appendCodePoint(cp);
            i+=Character.charCount(cp);
        }
        this.title = prefix(safeTitle.toString().replaceAll("\\s+", " ").trim(), 160);
        TextPreview preview = reviewText(plainText);
        this.text = preview.text;
        this.controlMarkers = preview.markers;
        this.previewClipped = preview.clipped;
    }

    // Directional formatting is not the same as RTL script. Preserve letters, accents,
    // joiners, variation selectors and emoji, while making invisible review controls explicit.
    private static boolean reviewControl(int cp) {
        return (Character.isISOControl(cp) && cp!='\n' && cp!='\t')
            || cp==0x061c || cp==0x200e || cp==0x200f || cp==0xfeff
            || cp>=0x202a && cp<=0x202e || cp>=0x2066 && cp<=0x206f
            || cp>=0xd800 && cp<=0xdfff; // isolated UTF-16 surrogate
    }

    static boolean safeSourceUrl(String url) {
        if (url==null || !Command.safeWebUrl(url)) return false;
        for (int i=0;i<url.length();) {
            int cp=url.codePointAt(i);
            if (reviewControl(cp) || Character.isISOControl(cp)) return false;
            i+=Character.charCount(cp);
        }
        return true;
    }

    private static String marker(int cp) {
        String hex=Integer.toHexString(cp).toUpperCase(Locale.ROOT);
        StringBuilder result=new StringBuilder("[U+");
        for(int n=hex.length();n<4;n++)result.append('0');
        return result.append(hex).append(']').toString();
    }

    private static final class TextPreview {
        final String text;
        final List<int[]> markers;
        final boolean clipped;
        TextPreview(String text,List<int[]> markers,boolean clipped) {
            this.text=text;this.markers=markers;this.clipped=clipped;
        }
    }

    /** Bound output before appending a code point or complete visible marker. */
    private static TextPreview reviewText(String plain) {
        StringBuilder visible=new StringBuilder(Math.min(plain.length(),PREVIEW_LIMIT));
        List<int[]> markers=new ArrayList<>();
        int i=0;
        while(i<plain.length()){
            int cp=plain.codePointAt(i), units=Character.charCount(cp);
            if(reviewControl(cp)){
                String token=marker(cp);
                if(visible.length()+token.length()>PREVIEW_LIMIT)break;
                int start=visible.length();visible.append(token);
                markers.add(new int[]{start,visible.length()});
            }else{
                if(visible.length()+units>PREVIEW_LIMIT)break;
                visible.appendCodePoint(cp);
            }
            i+=units;
        }
        return new TextPreview(visible.toString(),markers,i<plain.length());
    }

    static String sourceHost(String sourceUrl) {
        return URI.create(sourceUrl).getHost();
    }

    static String mediaType(String header) {
        return header == null ? "" : header.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    String openingExcerpt() {
        int end=Math.min(text.length(),EXCERPT_LIMIT);
        if(end>0 && end<text.length() && Character.isHighSurrogate(text.charAt(end-1)))end--;
        for(int[] span:controlMarkers)if(span[0]<end && end<span[1]){end=span[0];break;}
        return text.substring(0,end).trim();
    }

    /** The empty result means the selection must be made again. */
    String selectedExcerpt(int start, int end) {
        int left = Math.min(start, end);
        int right = Math.max(start, end);
        if (left < 0 || right > text.length() || left == right) return "";
        if (Character.isLowSurrogate(text.charAt(left))
                || Character.isHighSurrogate(text.charAt(right - 1))) return "";
        for(int[] span:controlMarkers)
            if(span[0]<left && left<span[1] || span[0]<right && right<span[1])return "";
        String excerpt = text.substring(left, right).trim();
        return excerpt.length() <= EXCERPT_LIMIT ? excerpt : "";
    }

    private static String prefix(String text, int limit) {
        int end = Math.min(text.length(), limit);
        if (end > 0 && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }

    /**
     * Conservative, bounded static-markup prefilter before Android's plain-text conversion.
     * Drop comments, raw/inert sections and explicit hidden or simple inline-hidden elements.
     * An unclosed hidden section is omitted to the end. Not a CSS/layout/browser renderer.
     * keepHead allows a safe title extraction pass before head/title are removed.
     */
    static String staticMarkup(String html, boolean keepHead){
        StringBuilder visible=new StringBuilder(html.length());
        int i=0;
        while(i<html.length()){
            int lt=html.indexOf('<',i);
            if(lt<0){visible.append(html,i,html.length());break;}
            visible.append(html,i,lt);
            if(html.startsWith("<!--",lt)){visible.append(' ');i=commentEnd(html,lt);continue;}
            if(declarationAt(html,lt)){visible.append(' ');i=declarationEnd(html,lt);continue;}
            HtmlTag tag=tagAt(html,lt);
            if(tag==null){visible.append('<');i=lt+1;continue;}
            if(tag.end<0)break; // ambiguous malformed quoted tag
            if(!tag.closing && (tag.hidden || inert(tag.name,keepHead))){
                visible.append(' ');i=skipElement(html,tag);continue;
            }
            visible.append(html,lt,tag.end);
            i=tag.end;
        }
        return visible.toString();
    }

    private static boolean inert(String name,boolean keepHead){
        switch(name){
            case "script":case "style":case "noscript":case "template":
            case "iframe":case "object":case "embed":case "svg":case "math":
            case "textarea":case "canvas":case "audio":case "video":
            case "xmp":case "plaintext":case "noembed":case "noframes":
                return true;
            default:return !keepHead&&(name.equals("head")||name.equals("title"));
        }
    }

    private static boolean rawText(String name){
        switch(name){
            case "script":case "style":case "title":case "textarea":
            case "iframe":case "xmp":case "noembed":case "noframes":
                return true;
            default:return false;
        }
    }

    private static boolean voidElement(String n){
        switch(n){
            case "area":case "base":case "br":case "col":case "embed":case "hr":
            case "img":case "input":case "link":case "meta":case "param":case "source":
            case "track":case "wbr":case "keygen":return true;
            default:return false;
        }
    }

    private static int commentEnd(String html,int start){
        int end=html.indexOf("-->",start+4);
        return end<0?html.length():end+3;
    }

    private static int skipElement(String html,HtmlTag start){
        if(voidElement(start.name))return start.end;
        if(start.name.equals("plaintext"))return html.length();
        if(rawText(start.name))return rawEnd(html,start.end,start.name);
        int depth=1,i=start.end;
        while(i<html.length()){
            int lt=html.indexOf('<',i);
            if(lt<0)return html.length();
            if(html.startsWith("<!--",lt)){i=commentEnd(html,lt);continue;}
            if(declarationAt(html,lt)){i=declarationEnd(html,lt);continue;}
            HtmlTag tag=tagAt(html,lt);
            if(tag==null){i=lt+1;continue;}
            if(tag.end<0)return html.length();
            if(!tag.closing&&tag.name.equals("plaintext"))return html.length();
            if(!tag.closing&&rawText(tag.name)){i=rawEnd(html,tag.end,tag.name);continue;}
            if(tag.name.equals(start.name)){
                if(tag.closing){if(--depth==0)return tag.end;}
                else if(!voidElement(tag.name))depth++;
            }
            i=tag.end;
        }
        return html.length();
    }

    private static int rawEnd(String html,int from,String name){
        int[] close=rawClose(html,from,name);
        return close==null?html.length():close[1];
    }

    /** Return the complete closing-tag span; incomplete or ambiguous raw text has no close. */
    private static int[] rawClose(String html,int from,String name){
        String close="</"+name;
        boolean script=name.equals("script"), escaped=false;
        for(int lt=from;lt<html.length();lt++){
            char c=html.charAt(lt);
            if(script){
                // HTML script data has legacy comment escape states. An apparent
                // nested <script> inside such a region can enter double-escaped
                // text, where the first </script> is not an actual end tag.
                // This is a static reader, not a browser tokenizer: omit the
                // remaining ambiguous raw region rather than exposing its text.
                if(escaped&&c=='>'&&lt>=from+2&&html.charAt(lt-1)=='-'&&html.charAt(lt-2)=='-')escaped=false;
                if(c=='<'&&!escaped&&html.startsWith("<!--",lt)){
                    escaped=true;lt+=3;continue;
                }
                if(c=='<'&&escaped&&asciiMatch(html,lt,"<script")&&lt+7<html.length()
                        &&tagDelimiter(html.charAt(lt+7)))return null;
            }
            if(c!='<')continue;
            int boundary=lt+close.length();
            if(boundary<html.length()&&asciiMatch(html,lt,close)&&tagDelimiter(html.charAt(boundary))){
                HtmlTag tag=tagAt(html,lt);
                if(tag!=null&&tag.closing&&name.equals(tag.name))return tag.end<0?null:new int[]{lt,tag.end};
            }
        }
        return null;
    }

    private static boolean asciiMatch(String text,int start,String lower){
        if(start+lower.length()>text.length())return false;
        for(int j=0;j<lower.length();j++){
            char c=text.charAt(start+j);
            if(c>='A'&&c<='Z')c=(char)(c+'a'-'A');
            if(c!=lower.charAt(j))return false;
        }
        return true;
    }

    // HTML tokenizer tag delimiters use ASCII whitespace, not Java Unicode
    // whitespace. A lookalike non-ASCII end tag must not close hidden content.
    private static boolean htmlWhitespace(char c){return c==' '||c=='\t'||c=='\n'||c=='\f'||c=='\r';}
    private static boolean tagDelimiter(char c){return c=='>'||c=='/'||htmlWhitespace(c);}

    private static boolean declarationAt(String html,int lt){
        return html.startsWith("<!",lt)||html.startsWith("<?",lt);
    }

    /** Conservative opaque declaration; never scan its quoted content as metadata. */
    private static int declarationEnd(String html,int lt){
        if(html.startsWith("<![CDATA[",lt)){
            int close=html.indexOf("]]>",lt+9);
            return close<0?html.length():close+3;
        }
        char quote=0;
        for(int i=lt+2;i<html.length();i++){
            char c=html.charAt(i);
            if(quote!=0){if(c==quote)quote=0;continue;}
            if(c=='\''||c=='"'){quote=c;continue;}
            if(c=='>')return i+1;
        }
        return html.length();
    }

    /**
     * Extract only an actual title element in an explicit document head.
     * Untrusted publisher-provided title, not verified site identity. Refuse markup
     * found in attributes, comments, raw/inert sections or the document body.
     * Optional/invalid head markup conservatively has no title.
     */
    static String headTitle(String html){
        boolean head=false, seenHtml=false;
        int i=html.startsWith("\uFEFF")?1:0;
        while(i<html.length()){
            int lt=html.indexOf('<',i);
            if(lt<0)return "";
            for(int j=i;j<lt;j++)if(!htmlWhitespace(html.charAt(j)))return "";
            if(html.startsWith("<!--",lt)){i=commentEnd(html,lt);continue;}
            if(declarationAt(html,lt)){i=declarationEnd(html,lt);continue;}
            HtmlTag tag=tagAt(html,lt);
            if(tag==null||tag.end<0||tag.closing)return "";
            i=tag.end;
            if(!head){
                if(tag.name.equals("html")&&!seenHtml){seenHtml=true;continue;}
                if(!tag.name.equals("head")||tag.hidden)return "";
                head=true;continue;
            }
            if(tag.name.equals("title")){
                int[] close=rawClose(html,tag.end,tag.name);
                if(close==null||tag.hidden||close[0]-tag.end>1000)return "";
                // Title is RCDATA; preserve literal angle brackets as text when the
                // Android adapter decodes entities, rather than reinterpreting tags.
                return html.substring(tag.end,close[0]).replace("<","&lt;").replace(">","&gt;");
            }
            switch(tag.name){
                case "base":case "link":case "meta": continue;
                case "script":case "style":case "template":case "noscript":
                    int skipped=skipElement(html,tag);
                    // HTML script-comment escape states can make a literal closing tag
                    // ambiguous to this deliberately small scanner. Do not infer title
                    // metadata after such a sequence inside skipped head content.
                    for(int j=tag.end;j+4<=skipped;j++)
                        if(html.startsWith("<!--",j))return "";
                    i=skipped;continue;
                default:return "";
            }
        }
        return "";
    }

    /** Preserve plain-text layout and mark unexpected controls in ResearchPage. */
    static String normalizeBody(String body, boolean html){
        String lines=body.replace("\r\n","\n").replace('\r','\n');
        if(html)lines=lines.replaceAll("[\\t ]+"," ").replaceAll("\\n{3,}","\n\n");
        int first=0,last=lines.length();
        while(first<last&&layoutWhitespace(lines.charAt(first)))first++;
        while(last>first&&layoutWhitespace(lines.charAt(last-1)))last--;
        // Plain text is source text, not HTML layout: keep indentation and spacing.
        return first==last?"":html?lines.substring(first,last):lines;
    }

    private static boolean layoutWhitespace(char c){return c==' '||c=='\n'||c=='\t';}

    private static final class HtmlTag {
        final String name;
        final int end;
        final boolean closing,hidden;
        HtmlTag(String name,int end,boolean closing,boolean hidden){
            this.name=name;this.end=end;this.closing=closing;this.hidden=hidden;
        }
    }

    private static boolean alpha(char c){return c>='a'&&c<='z'||c>='A'&&c<='Z';}
    private static boolean tagChar(char c){return alpha(c)||c>='0'&&c<='9'||c=='-'||c==':';}

    private static HtmlTag tagAt(String html,int start){
        int i=start+1,n=html.length();
        boolean closing=i<n&&html.charAt(i)=='/';
        if(closing)i++;
        if(i>=n||!alpha(html.charAt(i)))return null;
        int nameStart=i++;
        while(i<n&&tagChar(html.charAt(i)))i++;
        if(i<n&&!tagDelimiter(html.charAt(i)))return null;
        String name=html.substring(nameStart,i).toLowerCase(Locale.ROOT);
        int attrs=i;
        char quote=0;
        for(;i<n;i++){
            char c=html.charAt(i);
            if(quote!=0){if(c==quote)quote=0;continue;}
            if(c=='\''||c=='"'){quote=c;continue;}
            if(c=='>')return new HtmlTag(name,i+1,closing,!closing&&hiddenAttribute(html,attrs,i));
        }
        return new HtmlTag(name,-1,closing,false);
    }

    private static boolean hiddenAttribute(String html,int from,int end){
        int i=from;
        while(i<end){
            char c=html.charAt(i);
            if(htmlWhitespace(c)||c=='/'){i++;continue;}
            int begin=i;
            while(i<end){
                c=html.charAt(i);
                if(htmlWhitespace(c)||c=='='||c=='/')break;
                i++;
            }
            if(begin==i){i++;continue;}
            String name=html.substring(begin,i).toLowerCase(Locale.ROOT);
            while(i<end&&htmlWhitespace(html.charAt(i)))i++;
            String value="";
            if(i<end&&html.charAt(i)=='='){
                i++;
                while(i<end&&htmlWhitespace(html.charAt(i)))i++;
                if(i<end&&(html.charAt(i)=='\''||html.charAt(i)=='"')){
                    char quote=html.charAt(i++);int at=i;
                    while(i<end&&html.charAt(i)!=quote)i++;
                    value=html.substring(at,i);if(i<end)i++;
                }else{
                    int at=i;while(i<end&&!htmlWhitespace(html.charAt(i)))i++;
                    value=html.substring(at,i);
                }
            }
            if(name.equals("hidden")||name.equals("style")&&simpleHiddenStyle(value))return true;
        }
        return false;
    }

    private static boolean simpleHiddenStyle(String value){
        int from=0;
        while(from<value.length()){
            int end=value.indexOf(';',from);
            if(end<0)end=value.length();
            int colon=from;
            while(colon<end&&value.charAt(colon)!=':')colon++;
            if(colon<end){
                String key=value.substring(from,colon).trim().toLowerCase(Locale.ROOT);
                if(key.equals("display")||key.equals("visibility")){
                    String setting=value.substring(colon+1,end).trim().toLowerCase(Locale.ROOT);
                    int important=setting.indexOf('!');
                    if(important>=0)setting=setting.substring(0,important).trim();
                    if(key.equals("display")&&setting.equals("none")||key.equals("visibility")&&setting.equals("hidden"))return true;
                }
            }
            from=end+1;
        }
        return false;
    }
}
