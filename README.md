# ECU Monitor V1 — ชุดไฟล์แบบแบน (ไม่มีโฟลเดอร์)

1. อัปโหลดทุกไฟล์ในนี้ขึ้น GitHub ที่หน้าแรกของ repo (Add file -> Upload files) ยกเว้น build.yml
2. ไฟล์ build.yml ต้องอยู่ที่ .github/workflows/build.yml :
   Add file -> Create new file -> พิมพ์ชื่อ  .github/workflows/build.yml  (พิมพ์ / แล้วโฟลเดอร์จะสร้างเอง)
   -> เปิดไฟล์ build.yml ที่แนบ คัดลอกทั้งหมดมาวาง -> Commit
   (ถ้ามีไฟล์นี้อยู่แล้ว ให้กดแก้ไขแล้ววางทับ)
3. แท็บ Actions -> Build APK -> Run workflow -> โหลด ECU-Monitor-V1.0.apk
อัปเดตรอบต่อไป: อัปโหลดไฟล์ที่ได้ใหม่ทับชื่อเดิม แล้วกด Run workflow
