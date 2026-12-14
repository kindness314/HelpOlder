import re,subprocess,time,xml.etree.ElementTree as ET
SERIAL = None

def select_emulator(serial):
    global SERIAL
    SERIAL = None
    if not serial.strip():
        raise ValueError('An explicit emulator serial is required')
    for prop in ('ro.kernel.qemu', 'ro.boot.qemu'):
        value = subprocess.check_output(['adb', '-s', serial, 'shell', 'getprop', prop])
        if value.strip() == b'1':
            SERIAL = serial
            return
    raise RuntimeError('Refusing a non-QEMU target')

def adb(*args):
    if SERIAL is None:
        raise RuntimeError('Select a QEMU emulator first')
    return subprocess.check_output(['adb', '-s', SERIAL, *args]).decode('utf-8', errors='replace')
def shell(*args):return adb('shell',*args)
DUMP='/data/local/tmp/helpolder-remote-ui.xml'
def nodes():
    shell('uiautomator','dump',DUMP);return list(ET.fromstring(adb('exec-out','cat',DUMP)).iter('node'))
def tapnode(node):
    x,y,r,b=map(int,re.findall(r'\d+',node.get('bounds')));shell('input','tap',str((x+r)//2),str((y+b)//2))
def click(*labels,scroll=True):
    for i in range(5):
        ns=nodes()
        for n in ns:
            if n.get('text','').casefold() in [x.casefold() for x in labels] and n.get('enabled')=='true':tapnode(n);return
        if scroll:shell('input','swipe','520','1900','520','850','320')
        else:time.sleep(.3)
    raise AssertionError('Missing expected control: '+str(labels))
def clean():shell('rm','-f',DUMP)
