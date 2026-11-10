import sys
chars = set(chr(c) for c in range(0x20, 0x7F))
for hi in range(0xA1, 0xF8):
    for lo in range(0xA1, 0xFF):
        try:
            chars.add(bytes([hi, lo]).decode('gb2312'))
        except UnicodeDecodeError:
            pass
# 常见中文标点 / 符号补充（GB2312 之外的 Unicode 形式）
chars.update("·—…‘’“”〈〉《》「」『』【】〔〕（）：；，。、！？～￥％＃＠＆＊＋－＝")
open(sys.argv[1], 'w', encoding='utf-8').write(''.join(sorted(chars)))
print(len(chars))
