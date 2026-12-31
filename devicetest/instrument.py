"""Throwaway: lets the driver open a page from an intent and give the folder picker a starting folder."""
P = "app/src/main/kotlin/io/github/beesan/lfg/ui/MainActivity.kt"
t = open(P).read()
a = "            var page by rememberSaveable { mutableStateOf(Page.HOME) }\n"
assert t.count(a) == 1
t = t.replace(a, a + '            LaunchedEffect(Unit) { intent.getStringExtra("check")?.let { page = Page.valueOf(it) } }\n')
b = "                                pickGameFolder.launch(model.gameFolderStart(source))\n"
assert t.count(b) == 1
t = t.replace(b, '                                pickGameFolder.launch(intent.getStringExtra("at")?.let(android.net.Uri::parse) ?: model.gameFolderStart(source))\n')
open(P, "w").write(t)
