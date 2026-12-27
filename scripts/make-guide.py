import re, pathlib
src = pathlib.Path(__file__).parent.parent / 'app/src/main/java/com/quangdev/callmanager/Guide.kt'
text = src.read_text(encoding='utf-8')
sections = re.findall(r'GuideSection\("([^"]+)", """(.*?)"""\.trimIndent\(\)\)', text, re.S)
out = ['# QuangDev Call Manager v0.1 — Hướng dẫn sử dụng chi tiết\n',
       'Ứng dụng Android nội bộ quản lý cuộc gọi nhân viên: ghi âm tự động, ghi hình video khi bấm nút, '
       'báo cáo theo nhân viên, tự tải Google Drive khi có Wi-Fi.\n']
for title, body in sections:
    out.append(f'\n## {title}\n\n{body.strip()}\n')
dest = pathlib.Path(__file__).parent.parent / 'docs/Huong-dan-su-dung-QuangDevCallManager.md'
dest.write_text('\n'.join(out), encoding='utf-8')
print(f'guide sections={len(sections)} -> {dest}')
