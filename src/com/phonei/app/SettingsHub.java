package com.phonei.app;

/** Task-based settings: human goals first, diagnostics remain available without jargon. */
final class SettingsHub {
    static void render(MainActivity a){
        a.base(a.tr("Settings","सेटिंग्स"),false);
        ScreenWidgets.group(a,a.content,a.tr("AI & language","AI और भाषा"));
        ScreenWidgets.cards(a,a.content,
            card(a,"✳",a.tr("AI & offline","AI और ऑफ़लाइन"),a.modeStatus(),UiDesign.Tone.PRIMARY,"ai"),
            card(a,"文",a.tr("Language & appearance","भाषा और रूप"),a.tr("Language, appearance and theme","भाषा, रूप और थीम"),UiDesign.Tone.PRIMARY,"appearance"));
        ScreenWidgets.group(a,a.content,a.tr("Voice & shortcuts","आवाज़ और शॉर्टकट"));
        ScreenWidgets.cards(a,a.content,
            card(a,"◉",a.tr("Voice & wake word","आवाज़ और वेक वर्ड"),a.tr("Microphone, voice and wake test","माइक्रोफ़ोन, आवाज़ और परीक्षण"),UiDesign.Tone.VOICE,"voice"));
        ScreenWidgets.group(a,a.content,a.tr("Phone & tasks","फ़ोन और काम"));
        ScreenWidgets.cards(a,a.content,
            card(a,"⌘",a.tr("Device diagnostics","डिवाइस की जाँच"),a.tr("Device capabilities and diagnostics","डिवाइस क्षमता और जाँच"),UiDesign.Tone.DEVICE,"advanced"),
            card(a,"↻",a.tr("Routines & approvals","रूटीन और अनुमतियाँ"),a.tr("Learned routes and confirmations","सीखी रूटीन और पुष्टि"),UiDesign.Tone.AUTOMATION,"actions"),
            card(a,"⌕",a.tr("Web & research","वेब और खोज"),a.tr("Phone-side web and research","फ़ोन पर वेब और खोज"),UiDesign.Tone.RESEARCH,"browser"),
            card(a,"•",a.tr("Notifications","नोटिफिकेशन"),a.tr("App events, updates and suggestions","ऐप गतिविधियाँ, अपडेट और सुझाव"),UiDesign.Tone.NEUTRAL,"notifications"));
        ScreenWidgets.group(a,a.content,a.tr("Privacy & data","गोपनीयता और डेटा"));
        ScreenWidgets.cards(a,a.content,
            card(a,"◇",a.tr("Memory & learning","मेमोरी और सीखना"),a.tr("Local chats and adaptive preferences","लोकल चैट और अनुकूल पसंद"),UiDesign.Tone.NEUTRAL,"memory"),
            card(a,"✓",a.tr("Permissions & privacy","अनुमतियाँ और गोपनीयता"),a.tr("Control access and stored data","पहुँच और संग्रहित डेटा"),UiDesign.Tone.NEUTRAL,"privacy"));
    }
    private static ScreenWidgets.Card card(MainActivity a,String icon,String title,String detail,UiDesign.Tone tone,String page){
        return new ScreenWidgets.Card(icon,title,detail,tone,()->a.navigateDestination(page));
    }
    private SettingsHub(){}
}
