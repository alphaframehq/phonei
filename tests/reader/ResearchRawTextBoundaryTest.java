package com.phonei.app;

/** Authored HTML/token boundaries only; no browser, network, device, or executed script. */
public final class ResearchRawTextBoundaryTest {
    static int checks,failed;
    static void expect(String want,String got,String label){checks++;if(!want.equals(got)){failed++;System.err.println("FAIL "+label+" expected="+want+" actual="+got);}}
    static void safe(String html,String expected,String label){expect(expected,ResearchPage.staticMarkup(html,false),label);}
    public static void main(String[] args){
        // HTML tag-name delimiter is ASCII whitespace, slash or >; a Unicode
        // whitespace character inside the name is NOT the raw element's end tag.
        for(String name:new String[]{"script","style","textarea","xmp","iframe"}){
            for(String boundary:new String[]{"\u2003","\u2028","\u001c"})
                safe("before<"+name+">HIDDEN_A</"+name+boundary+">HIDDEN_B</"+name+">after","before after",name+" false Unicode closer");
            for(String boundary:new String[]{" ","\t","\n","\f","\r","/"})
                safe("before<"+name+">HIDDEN_A</"+name+boundary+">after","before after",name+" ordinary ASCII closer");
        }
        expect("Real",ResearchPage.headTitle("<head><script>HIDDEN</script\u2003><title>FALSE_TITLE</title></script><title>Real</title></head>"),"title remains outside real script");
        expect("",ResearchPage.headTitle("\u2003<head><title>FALSE_TITLE</title></head>"),"non-HTML leading whitespace cannot create a valid explicit head");
        safe("before<div hidden>HIDDEN</div\u2003>HIDDEN_TAIL</div>after","before after","hidden nonraw false Unicode closer");
        safe("before<script><!--<script></script>HIDDEN_TAIL</script>after","before ","double-escaped script ambiguous tail omitted");
        safe("before<script><!--<ScRiPt\t></sCrIpT>HIDDEN_TAIL</script>after","before ","mixed case double escape");
        safe("before<script><!--<script/>HIDDEN</script>HIDDEN_TAIL</script>after","before ","double escape slash boundary");
        safe("before<div hidden><script><!--<script></script>HIDDEN_TAIL</div>HIDDEN_MORE</script>after","before ","nested hidden raw ambiguity");
        safe("before<script><!--ordinary legacy wrapper--></script>after","before after","ordinary legacy wrapper retained visible suffix");
        safe("before<script><!--ordinary legacy wrapper</script>after","before after","escaped close without nested script is valid");
        safe("before<script><!-->ordinary text <script>HIDDEN</script>after","before after","escape marker immediately ended by >");
        safe("before<script><!--ordinary --><script>HIDDEN</script>after","before after","escape ends before apparent nested tag");
        safe("before<script><!--<scripty>HIDDEN</script>after","before after","nonmatching nested token remains ordinary raw content");
        safe("before<script><!--<script\u2003>HIDDEN</script>after","before after","non-HTML whitespace opener does not enter double escape");
        safe("before<script>var x='<script>';HIDDEN</script>after","before after","nested token without escape is ordinary script content");
        expect("",ResearchPage.headTitle("<head><script><!--<script></script><title>FALSE</title></script><title>Real</title></head>"),"conservative ambiguous title refusal retained");
        // 512KiB Reader input cap; no repeated suffix rescans on escaped script.
        StringBuilder large=new StringBuilder("before<script><!--");
        for(int i=0;i<20000;i++)large.append("<x>");
        large.append("</script>after");safe(large.toString(),"before after","bounded escaped nonmatching token scan");
        System.out.println("RAW_TEXT_BOUNDARY checks="+checks+" failures="+failed);
        if(failed>0)throw new AssertionError("raw text boundary regression");
    }
}
