--  Zen Nitro — входы для Kotlin (JNI, класс com.zen.blaster.core.Spark) и
--  для проверочной программы на ПК (zen_shield_run).
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with System;
with Zen_Types; use Zen_Types;

package Zen_Jni with SPARK_Mode => Off is

   function Armor (Env, Cls : System.Address) return C_Int
     with Export, Convention => C, External_Name => "Java_com_zen_blaster_core_Spark_armor";
   function Sigsys_Count (Env, Cls : System.Address) return C_Int
     with Export, Convention => C, External_Name => "Java_com_zen_blaster_core_Spark_sigsysCount";
   function Last_Syscall (Env, Cls : System.Address) return C_Int
     with Export, Convention => C, External_Name => "Java_com_zen_blaster_core_Spark_lastSyscall";
   function File_Limit (Env, Cls : System.Address) return C_Int
     with Export, Convention => C, External_Name => "Java_com_zen_blaster_core_Spark_fileLimit";
   function Shield (Env, Cls : System.Address; Port, Strategy : C_Int) return C_Int
     with Export, Convention => C, External_Name => "Java_com_zen_blaster_core_Spark_shield";
   function Version (Env, Cls : System.Address) return C_Int
     with Export, Convention => C, External_Name => "Java_com_zen_blaster_core_Spark_version";

   function Shield_Run (Port, Strategy : C_Int) return C_Int
     with Export, Convention => C, External_Name => "zen_shield_run";

end Zen_Jni;
