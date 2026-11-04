import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:webview_flutter/webview_flutter.dart';
import 'package:webview_flutter_android/webview_flutter_android.dart';

// 游戏本体（HTML）放在 android/app/src/main/assets/www，用 WebView 打开。
// 计步和蓝牙交换在 MainActivity.kt 里，经 EventChannel 推过来，再转给网页里的 window.ppNative。
const _native = MethodChannel('pokepet/native');
const _events = EventChannel('pokepet/events');

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.immersiveSticky);
  SystemChrome.setPreferredOrientations([DeviceOrientation.portraitUp]);
  runApp(const PokePetApp());
}

class PokePetApp extends StatelessWidget {
  const PokePetApp({super.key});

  @override
  Widget build(BuildContext context) => const MaterialApp(
        debugShowCheckedModeBanner: false,
        home: GameScreen(),
      );
}

class GameScreen extends StatefulWidget {
  const GameScreen({super.key});

  @override
  State<GameScreen> createState() => _GameScreenState();
}

class _GameScreenState extends State<GameScreen> with WidgetsBindingObserver {
  late final WebViewController _web;
  StreamSubscription<dynamic>? _sub;
  bool _ready = false;
  bool _splash = true; // 游戏准备好之前盖一层加载画面，免得先看到黑屏
  final List<String> _queue = [];

  void _hideSplash(Duration wait) {
    Future.delayed(wait, () {
      if (mounted && _splash) setState(() => _splash = false);
    });
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _web = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.unrestricted)
      ..setBackgroundColor(Colors.black)
      ..addJavaScriptChannel('PPBridge', onMessageReceived: _fromGame)
      ..setNavigationDelegate(NavigationDelegate(onPageFinished: (_) {
        _ready = true;
        for (final js in _queue) {
          _web.runJavaScript(js);
        }
        _queue.clear();
        _native.invokeMethod('steps');
      }))
      ..loadRequest(Uri.parse('file:///android_asset/www/watch_home_demo.html#pokepet@home'));
    final p = _web.platform;
    if (p is AndroidWebViewController) {
      p.setMediaPlaybackRequiresUserGesture(false);
    }
    _sub = _events.receiveBroadcastStream().listen(_toGame);
    _hideSplash(const Duration(seconds: 12)); // 保险：游戏一直没发「准备好」也不要永远挡着
  }

  // 游戏 -> 原生（蓝牙操作）
  void _fromGame(JavaScriptMessage m) {
    try {
      final o = jsonDecode(m.message);
      if (o is Map && o['t'] == 'bt') _native.invokeMethod('bt', o);
      if (o is Map && o['t'] == 'file') _native.invokeMethod('file', o);
      if (o is Map && o['t'] == 'ready') _hideSplash(const Duration(milliseconds: 500));
    } catch (_) {
      // 格式不对就忽略
    }
  }

  // 原生 -> 游戏（计步、蓝牙事件）
  void _toGame(dynamic e) {
    final js = 'window.ppNative && window.ppNative(${jsonEncode(e)});';
    if (_ready) {
      _web.runJavaScript(js);
    } else if (_queue.length < 50) {
      _queue.add(js);
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _native.invokeMethod('steps');
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _sub?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
        backgroundColor: Colors.black,
        body: Stack(fit: StackFit.expand, children: [
          SafeArea(child: WebViewWidget(controller: _web)),
          IgnorePointer(
            ignoring: !_splash,
            child: AnimatedOpacity(
              opacity: _splash ? 1 : 0,
              duration: const Duration(milliseconds: 350),
              child: Container(
                color: Colors.black,
                alignment: Alignment.center,
                child: Column(mainAxisSize: MainAxisSize.min, children: [
                  Image.asset('assets/icon.png', width: 144, height: 144),
                  const SizedBox(height: 22),
                  const SizedBox(
                      width: 26,
                      height: 26,
                      child: CircularProgressIndicator(strokeWidth: 3, color: Color(0xFFFFD75A))),
                ]),
              ),
            ),
          ),
        ]),
      );
}
