package com.phonei.app;

/** Information architecture: six operational engines, separate personal-data controls. */
final class SettingsHub {
    static void render(MainActivity a){
        a.base(a.tr("Settings","सेटिंग्स"),false);
        ScreenWidgets.group(a,a.content,a.tr("Phonei engines","Phonei इंजन"));
        ScreenWidgets.cards(a,a.content,
            card(a,"◉",a.tr("Voice & wake word","आवाज़ और वेक वर्ड"),a.tr("Microphone, voice and wake test","माइक्रोफ़ोन, आवाज़ और परीक्षण"),UiDesign.Tone.VOICE,"voice"),
            card(a,"文",a.tr("Adaptive language","अनुकूल भाषा"),a.tr("Language, appearance and theme","भाषा, रूप और थीम"),UiDesign.Tone.PRIMARY,"appearance"),
            card(a,"✳",a.tr("Intelligence router","इंटेलिजेंस राउटर"),a.modeStatus(),UiDesign.Tone.PRIMARY,"ai"),
            card(a,"⌘",a.tr("Device engine","डिवाइस इंजन"),a.tr("Device capabilities and diagnostics","डिवाइस क्षमता और जाँच"),UiDesign.Tone.DEVICE,"advanced"),
            card(a,"↻",a.tr("Action engine","एक्शन इंजन"),a.tr("Learned routes and confirmations","सीखी रूटीन और पुष्टि"),UiDesign.Tone.AUTOMATION,"actions"),
            card(a,"⌕",a.tr("Browser engine","ब्राउज़र इंजन"),a.tr("Phone-side web and research","फ़ोन पर वेब और खोज"),UiDesign.Tone.RESEARCH,"browser"));
        ScreenWidgets.group(a,a.content,a.tr("Your data","आपका डेटा"));
        ScreenWidgets.cards(a,a.content,
            card(a,"◇",a.tr("Memory & learning","मेमोरी और सीखना"),a.tr("Local chats and adaptive preferences","लोकल चैट और अनुकूल पसंद"),UiDesign.Tone.NEUTRAL,"memory"),
            card(a,"✓",a.tr("Permissions & privacy","अनुमतियाँ और गोपनीयता"),a.tr("Control access and stored data","पहुँच और संग्रहित डेटा"),UiDesign.Tone.NEUTRAL,"privacy"));
    }
    private static ScreenWidgets.Card card(MainActivity a,String icon,String title,String detail,UiDesign.Tone tone,String page){
        return new ScreenWidgets.Card(icon,title,detail,tone,()->a.go(page));
    }
    private SettingsHub(){}
}
