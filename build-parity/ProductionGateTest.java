package com.phonei.app;
/** JVM checks of the actual development-provider predicate; no provider calls. */
public final class ProductionGateTest {
    public static void main(String[] args) {
        int count=0;
        for (String id : new String[]{"com.phonei.app","com.phonei.app.direct",
                "com.phonei.app.dev","com.phonei.app.direct.dev","com.phonei.app.dev.evil","other.app"}) {
            for (boolean debug : new boolean[]{false,true}) {
                boolean expected=debug&&(id.equals("com.phonei.app.dev")||id.equals("com.phonei.app.direct.dev"));
                if(DevProviderClient.allowedBuild(id,debug)!=expected)
                    throw new AssertionError("Dev-provider package/debug gate");
                count++;
            }
        }
        System.out.println(count+" development-provider gate assertions passed");
    }
}
