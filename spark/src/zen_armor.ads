--  Zen Nitro — броня процесса (то, что у INCY в Rust: xray_core::process
--  block_sigpipe, raise_file_limit, и SIGSYS-обработчик перед загрузкой ядра).
--
--  • SIGSYS: seccomp Android убивает процесс за запрещённый системный вызов
--    (Go и сторонние библиотеки иногда зовут clone3, faccessat2, pidfd_* и
--    т. п.). Обработчик кладёт в регистр результата -ENOSYS — вызов просто
--    «не поддерживается», и рантайм идёт запасным путём.
--  • SIGPIPE: запись в закрытый сокет не убивает процесс.
--  • RLIMIT_NOFILE: мягкий предел открытых файлов поднят до жёсткого.
--
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Types; use Zen_Types;

package Zen_Armor with SPARK_Mode => Off is

   --  Ставит броню. Биты ответа: 1 — SIGSYS, 2 — SIGPIPE, 4 — предел поднят.
   function Install return C_Int
     with Export, Convention => C, External_Name => "zen_armor_install";

   --  Сколько запрещённых вызовов перехвачено и номер последнего.
   function Sigsys_Count return C_Int
     with Export, Convention => C, External_Name => "zen_armor_sigsys_count";
   function Last_Syscall return C_Int
     with Export, Convention => C, External_Name => "zen_armor_last_syscall";

   --  Мягкий предел открытых файлов после Install.
   function File_Limit return C_Int
     with Export, Convention => C, External_Name => "zen_armor_file_limit";

end Zen_Armor;
