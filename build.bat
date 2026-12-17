@echo off
if not exist out mkdir out
javac -encoding UTF-8 -cp "lib/*" -d out src\*.java && java -cp "out;lib/*" Main
