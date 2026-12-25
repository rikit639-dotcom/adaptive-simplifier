### Release Notes: v3.2.0

**English**
* Added configurable author-node search radius for other ways (km, `0` = same way only).
* Sped up node lookup with a spatial index and removed redundant simplification passes; added Cancel and balanced progress bar.
* Fixed thread safety, endpoint and special-node protection, merge self-intersection checks, and Undo/Redo `modified` flags.

**Russian**
* Добавлен настраиваемый радиус поиска авторских точек из других линий (км, `0` = только эта линия).
* Ускорено переназначение узлов через пространственный индекс и убран лишний прогон упрощения; добавлены отмена и равномерный прогресс-бар.
* Исправлены потокобезопасность, защита концов и особых локальных узлов, проверка самопересечений при слиянии и флаги `modified` в Undo/Redo.