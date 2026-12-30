package com.phonei.emulator;

/** Android O uses accessibility text=hint for an empty editor, with a real hint flag. */
final class LegacyEditorReadback {
    static boolean matches(String expected,CharSequence text,CharSequence hint,boolean showingHint){
        if(expected==null)return false;
        boolean hasHint=hint!=null&&hint.length()>0;
        if(showingHint)
            return expected.isEmpty()&&hasHint&&text!=null&&hint.toString().contentEquals(text);
        if(expected.isEmpty())
            return !hasHint&&(text==null||text.length()==0);
        return text!=null&&expected.contentEquals(text);
    }
    private LegacyEditorReadback(){}
}
