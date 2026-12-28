// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Config;
using Meltype.Conversion;
using Meltype.Conversion.Engines;
using Meltype.Input;
using Meltype.Learning;
using static Meltype.DevTools.TypingHarness;

namespace Meltype.Tests;

public static class ContextualLearningTests
{
    [Fact]
    public static void ExtractCues_SeparatesParticlesAndAssignsRarity()
    {
        var cues = ContextualLearning.ExtractCues("VRCに友人を");
        Assert.Equal(2, cues.Count);
        Assert.Equal("VRCに", cues[0].Key);
        Assert.Equal(1.0, cues[0].Weight);
        Assert.Equal("友人を", cues[1].Key);
        Assert.True(cues[1].Weight < 0.85, "一般名詞は 1 回で発火しない重み");

        var forFriend = ContextualLearning.ExtractCues("友人のために");
        Assert.Equal("友人のために", Assert.Single(forFriend).Key);
    }

    [Fact]
    public static void HighRarityCue_FiresAfterOneCommit_WithoutPollutingOtherParticlesOrCommonNouns()
    {
        var history = new ConversionHistory(null);

        // 「VRCに友人を墜とす」を 1 回だけ選び直して確定
        history.Remember("おとす", "墜とす", preceding: "VRCに友人を", changed: true);

        // レア語 VRCに は 1 回目から即発火する
        Assert.Equal("墜とす", history.Get("おとす", preceding: "VRCに彼女を", engineText: "落とす"));
        // 活用形にも語幹一致で効く
        Assert.Equal("墜とした", history.Get("おとした", preceding: "VRCに彼女を", engineText: "落とした"));

        // 助詞が違う「VRCを」では発火しない
        Assert.Null(history.Get("おとす", preceding: "VRCを", engineText: "落とす"));
        // 一般名詞「友人を」や「友人のために」では 1 回では暴発しない
        Assert.Null(history.Get("おとす", preceding: "友人のために", engineText: "落とす"));
        Assert.Null(history.Get("おとす", preceding: "落とし穴に友人を", engineText: "落とす"));
        // 文脈なしのグローバル学習も汚染しない
        Assert.Null(history.Get("おとす"));
    }

    [Fact]
    public static void CommonNounCue_RequiresMultipleOccurrencesToFire()
    {
        var history = new ConversionHistory(null);

        history.Remember("おとす", "墜とす", preceding: "友人を", changed: true);
        Assert.Null(history.GetContextual("おとす", preceding: "友人を", engineText: "落とす"));

        history.Remember("おとす", "墜とす", preceding: "友人を", changed: true);
        Assert.Null(history.GetContextual("おとす", preceding: "友人を", engineText: "落とす"));

        history.Remember("おとす", "墜とす", preceding: "友人を", changed: true);
        Assert.Equal("墜とす", history.GetContextual("おとす", preceding: "友人を", engineText: "落とす"));
    }

    [Fact]
    public static void RechoosingCandidate_OverridesContextualPreference()
    {
        var history = new ConversionHistory(null);

        history.Remember("おとす", "墜とす", preceding: "VRCに", changed: true);
        Assert.Equal("墜とす", history.Get("おとす", preceding: "VRCに", engineText: "落とす"));

        // 別の表記を選び直すと前の表記が減衰し、新しい表記に切り替わる
        history.Remember("おとす", "堕とす", preceding: "VRCに", changed: true);
        Assert.Equal("堕とす", history.Get("おとす", preceding: "VRCに", engineText: "落とす"));
    }

    [Fact]
    public static void KeyboardPipeline_DistinguishesVrcNiAndVrcWoAfterSingleChoice()
    {
        var history = new ConversionHistory(null);
        var converter = new SplitConverter(new()
        {
            ["おとす"] = [new("おとす", "落とす")],
            ["おとした"] = [new("おとした", "落とした")],
        });
        IReadOnlyList<string> More(string reading) => reading switch
        {
            "おとす" => ["落とす", "墜とす", "堕とす"],
            "おとした" => ["落とした", "墜とした", "堕とした"],
            _ => [],
        };

        // 1. 「VRCに友人を」の後ろで「おとす」を「墜とす」に選び直して確定
        var k1 = new Keyboard(history: history, converter: converter, moreCandidates: More);
        k1.Host.PrecedingText = "VRCに友人を";
        k1.Type("otosu ");
        Assert.Equal("落とす", k1.Showing);
        k1.Press(VirtualKeys.Space);
        Assert.Equal("墜とす", k1.Showing);
        k1.Type("\n");

        // 2. 「VRCに彼女を」の後ろでは 1 発で「墜とす」が出る
        var k2 = new Keyboard(history: history, converter: converter, moreCandidates: More);
        k2.Host.PrecedingText = "VRCに彼女を";
        k2.Type("otosu ");
        Assert.Equal("墜とす", k2.Showing);

        // 3. 活用形「おとした」でも「VRCに彼女を」の後ろなら「墜とした」が出る
        var k3 = new Keyboard(history: history, converter: converter, moreCandidates: More);
        k3.Host.PrecedingText = "VRCに彼女を";
        k3.Type("otoshita ");
        Assert.Equal("墜とした", k3.Showing);

        // 4. 助詞が違う「VRCを」では普通に「落とす」のまま
        var k4 = new Keyboard(history: history, converter: converter, moreCandidates: More);
        k4.Host.PrecedingText = "VRCを";
        k4.Type("otosu ");
        Assert.Equal("落とす", k4.Showing);

        // 5. 「友人のために」や単体入力でも暴発せず「落とす」のまま
        var k5 = new Keyboard(history: history, converter: converter, moreCandidates: More);
        k5.Host.PrecedingText = "友人のために";
        k5.Type("otosu ");
        Assert.Equal("落とす", k5.Showing);

        var k6 = new Keyboard(history: history, converter: converter, moreCandidates: More);
        k6.Type("otosu ");
        Assert.Equal("落とす", k6.Showing);
    }

    [Fact]
    public static void RealV2Engine_SingleSentenceAndSeparateClauses_WorkWithoutZenzai()
    {
        var history = new ConversionHistory(null);
        var converter = new EngineConverter(Meltype.Detection.CompositionDetector.CreateDefault().Engine);

        // モックなしの本物の V2 Core エンジン (Zenzai なし) で「VRCに友人を墜とす」を学習させる
        var k1 = new Keyboard(history: history, converter: converter);
        k1.Host.PrecedingText = "VRCに友人を";
        k1.Type("otosu ");
        for (var n = 0; n < 20 && k1.Showing != "墜とす"; n++) k1.Press(VirtualKeys.Space);
        Assert.Equal("墜とす", k1.Showing);
        k1.Type("\n");

        // 1 文まるごと打っても「VRCに」を拾って「墜とす」になり、「VRCを」「友人のために」は「落とす」のまま
        var k2 = new Keyboard(history: history, converter: converter);
        k2.Type("VRCnikanojowootosu ");
        Assert.Equal("VRCに彼女を墜とす", k2.Showing);

        var k3 = new Keyboard(history: history, converter: converter);
        k3.Type("VRCwootosu ");
        Assert.Equal("VRCを落とす", k3.Showing);

        var k4 = new Keyboard(history: history, converter: converter);
        k4.Type("yuujinnnotameniotosu ");
        Assert.Equal("友人のために落とす", k4.Showing);

        // 活用形「おとした」も「VRCに」の後ろなら 1 発で「墜とした」になる
        var k5 = new Keyboard(history: history, converter: converter);
        k5.Type("VRCnikanojowootoshita ");
        Assert.Equal("VRCに彼女を墜とした", k5.Showing);
    }

    [Fact]
    public static void JsonPersistence_SavesReloadsClearsAndSurvivesCorruptInput()
    {
        using var directory = new TempDirectory();
        var time = new FakeTimeProvider();
        var saves = new LearningSaves(TimeSpan.FromSeconds(2), time);
        var path = directory.File("conversions.json");
        var contextualPath = directory.File("contextual-conversions.json");

        var history = new ConversionHistory(path, saves);
        history.Remember("おとす", "墜とす", preceding: "VRCに友人を", changed: true);
        Assert.False(File.Exists(contextualPath), "確定した直後は遅延保存なのでまだ書かない");

        saves.FlushAll();
        Assert.True(File.Exists(contextualPath), "FlushAll で contextual-conversions.json に保存する");
        Assert.False(File.Exists(path), "強い文脈手がかりの学習は文脈なしの conversions.json に書かない");

        // 再起動相当: 新しい ConversionHistory で読み直す
        var reloaded = new ConversionHistory(path);
        Assert.Equal("墜とす", reloaded.Get("おとす", preceding: "VRCに彼女を", engineText: "落とす"));
        Assert.Equal("墜とした", reloaded.Get("おとした", preceding: "VRCに彼女を", engineText: "落とした"));
        Assert.Null(reloaded.Get("おとす", preceding: "VRCを", engineText: "落とす"));
        Assert.Null(reloaded.Get("おとす"));

        // Clear で即座に消える
        reloaded.Clear();
        var afterClear = new ConversionHistory(path);
        Assert.Null(afterClear.Get("おとす", preceding: "VRCに彼女を", engineText: "落とす"));

        // 壊れた JSON や不正値があっても落ちない
        File.WriteAllText(contextualPath, """{"Exact":{"VRCに\tおとす":{"墜とす":{"Score":-1},"":null},"invalid":{}},"Stem":null}""");
        var safe = new ConversionHistory(path);
        Assert.Null(safe.Get("おとす", preceding: "VRCに彼女を", engineText: "落とす"));
    }

    [Fact]
    public static void RunnerUpReranking_PromotesLowScoreAndSecondaryCandidatesToSecondPlace()
    {
        var history = new ConversionHistory(null);
        var converter = new EngineConverter(Meltype.Detection.CompositionDetector.CreateDefault().Engine);

        // 1. 一般名詞「友人を」で 1 回だけ「墜とす」を選んだ場合:
        //    1 位は暴発せず「落とす」のまま、2 位に「墜とす」が繰り上がる (Space 1 回で届く)
        history.Remember("おとす", "墜とす", preceding: "VRCに友人を", changed: true);
        var kCommon = new Keyboard(history: history, converter: converter);
        kCommon.Host.PrecedingText = "落とし穴に友人を";
        kCommon.Type("otosu ");
        Assert.Equal("落とす", kCommon.Showing);
        kCommon.Press(VirtualKeys.Space);
        Assert.Equal("墜とす", kCommon.Showing);

        // 2. 同じレア文脈で 2 つの表記を学んだ場合: 1 位に最有力、2 位に次点、3 位に元の候補が並ぶ
        history.Remember("おとす", "堕とす", preceding: "VRCに", changed: true);
        history.Remember("おとす", "墜とす", preceding: "VRCに", changed: true);
        history.Remember("おとす", "墜とす", preceding: "VRCに", changed: true);
        var kMulti = new Keyboard(history: history, converter: converter);
        kMulti.Host.PrecedingText = "VRCに彼女を";
        kMulti.Type("otosu ");
        Assert.Equal("墜とす", kMulti.Showing);
        kMulti.Press(VirtualKeys.Space);
        Assert.Equal("堕とす", kMulti.Showing);
        kMulti.Press(VirtualKeys.Space);
        Assert.Equal("落とす", kMulti.Showing);
    }

    [Fact]
    public static void RightContextAndDictCost_DistinguishModifiersInRealV2Engine()
    {
        var history = new ConversionHistory(null);
        var engine = Meltype.Detection.CompositionDetector.CreateDefault().Engine;
        var converter = new EngineConverter(engine);

        // V2 辞書の生起コスト連動: 一般語はコストあり、未知語は null → レア度 1.0
        var dict = engine.Converter.Dictionary;
        Assert.Null(dict.MinSurfaceCost("ZzzUnknownWord"));
        Assert.NotNull(dict.MinSurfaceCost("時間"));
        Assert.Equal(1.0, ContextualLearning.RarityWeight("VRC", dict.MinSurfaceCost));

        // 右文脈: 「厚い本」と「熱いお茶」をそれぞれ 1 回学習
        history.Remember("あつい", "厚い", preceding: "", changed: true, following: "本", surfaceCost: dict.MinSurfaceCost);
        history.Remember("あつい", "熱い", preceding: "", changed: true, following: "お茶", surfaceCost: dict.MinSurfaceCost);

        var kBook = new Keyboard(history: history, converter: converter);
        kBook.Type("atuihonn ");
        Assert.Equal("厚い本", kBook.Showing);

        var kTea = new Keyboard(history: history, converter: converter);
        kTea.Type("atuiocha ");
        Assert.Equal("熱いお茶", kTea.Showing);

        // カーソル後ろのテキスト (FollowingText) でも右文脈が効く
        var kFollowing = new Keyboard(history: history, converter: converter);
        kFollowing.Host.FollowingText = "本を読む";
        kFollowing.Type("atui ");
        Assert.Equal("厚い", kFollowing.Showing);
    }
}
