package com.phonei.app;

/** Synthetic fixture only. No real credentials, output text, network or TTS. */
public class GatewayBearerGuardTest {
    private static int checks;
    private static void require(boolean value) {
        if (!value) throw new AssertionError("privacy guard invariant");
        checks++;
    }
    private static void scenario(String synthetic, String... chunks) {
        String all = String.join("", chunks);
        StringBuilder shown = new StringBuilder();
        boolean stopped = false;
        try (GatewayBearerGuard g = new GatewayBearerGuard(synthetic)) {
            try {
                for (String chunk : chunks) {
                    shown.append(g.push(chunk));
                    require(shown.indexOf(synthetic) < 0);
                }
                shown.append(g.finish());
            } catch (GatewayBearerGuard.Blocked ignored) { stopped = true; }
        }
        require(stopped == all.contains(synthetic));
        require(shown.indexOf(synthetic) < 0);
        require(stopped || shown.toString().equals(all));
    }
    private static String word(int size, int mask) {
        StringBuilder x = new StringBuilder();
        for(int i=0;i<size;i++) x.append((mask&(1<<i))==0?'a':'b');
        return x.toString();
    }
    public static void main(String[] args) {
        String synthetic = "SYNTHETIC_ONLY-A.B_0123";
        require(GatewayBearerGuard.contains("paste "+synthetic, synthetic));
        require(!GatewayBearerGuard.contains("similar "+synthetic.toLowerCase(java.util.Locale.ROOT), synthetic));
        require(!GatewayBearerGuard.contains("",synthetic));
        require(!GatewayBearerGuard.contains("anything",""));
        scenario(synthetic, "Visible ", "SYNTHETIC_ONLY", "-A.B_", "0123", "hidden suffix");
        scenario(synthetic, "Hello 😃", " synthetic-only", " tail");
        scenario("abaaba", "ab","aab","a");
        scenario("aaab", "aaaa","a","b");
        scenario("a","xyz","a");
        scenario("PH_TEST-123","PH_TEST","-12","3");
        scenario("PH_TEST-123","good ","PH_TE","ST-12");
        scenario("PH_TEST-123","P","H_","\n","TEST-123");
        scenario("PH_TEST-123","P","H_","OTHER");
        try (GatewayBearerGuard g = new GatewayBearerGuard(synthetic)) {
            require(g.push("Hello. ").equals("Hello. "));
            require(g.push("SYNTHETIC").isEmpty());
            g.close();
            try { g.finish(); throw new AssertionError("cancel flushed"); }
            catch (GatewayBearerGuard.Blocked expected) { require(true); }
        }
        for(int n=1;n<=5;n++) for(int sm=0;sm<(1<<n);sm++) {
            String s=word(n,sm);
            for(int m=0;m<=8;m++) for(int tm=0;tm<(1<<m);tm++) {
                String t=word(m,tm);
                for(int split=0;split<=m;split++) scenario(s,t.substring(0,split),t.substring(split));
                String[] chars=new String[m];for(int i=0;i<m;i++)chars[i]=t.substring(i,i+1);
                scenario(s,chars);
            }
        }
        System.out.println("Gateway bearer guard synthetic assertions passed: "+checks);
    }
}
