# R8 keeps manifest-referenced components (MainActivity, AutoPlayService,
# PlayerActivity, receivers) automatically, so no extra keep rules are needed.
#
# Play Protect friendly: nothing exotic here — just shrink + rename.
-keepattributes SourceFile,LineNumberTable
