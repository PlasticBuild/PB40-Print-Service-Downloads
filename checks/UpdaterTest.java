package com.plasticbuild.pb40print;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.io.IOException;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowSigningInfo;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class UpdaterTest {
  private static JSONObject release(String tag, String name) throws Exception {
    String url = "https://github.com/PlasticBuild/PB40-Print-Service-Downloads/releases/download/" + tag + "/" + name;
    JSONObject asset =
        new JSONObject()
            .put("name", name)
            .put("browser_download_url", url)
            .put("state", "uploaded")
            .put("size", 400000)
            .put("digest", "sha256:" + new String(new char[64]).replace('\0', '0'));
    return new JSONObject()
        .put("draft", false)
        .put("prerelease", false)
        .put("tag_name", tag)
        .put("assets", new JSONArray().put(asset));
  }

  @Test public void acceptsOnlyNewerStablePB40Versions() throws Exception {
    for (String name : new String[] {"PB40-Print-Service.apk", "PB40-Print-Service-0.10.0.apk"}) {
      JSONObject json = release("v0.10.0", name);
      assertEquals("0.10.0", UpdateRelease.parse(json, "0.9.7").version);
      assertNull(UpdateRelease.parse(json, "0.10.0"));
      assertNull(UpdateRelease.parse(json, "0.11.3"));
    }
    for (String flag : new String[] {"draft", "prerelease"}) {
      JSONObject json = release("v0.10.0", "PB40-Print-Service.apk").put(flag, true);
      assertThrows(IOException.class, () -> UpdateRelease.parse(json, "0.9.7"));
    }
    for (String tag : new String[] {"v1.1", "v2.0.0-beta", "../v0.3.0", "v9999999.0.0"})
      assertThrows(IOException.class, () -> UpdateRelease.parse(release(tag, "PB40-Print-Service.apk"), "0.3.2"));
  }

  @Test public void rejectsOtherAppsPrivateRepositoryAndWrongVersions() throws Exception {
    for (String name : new String[] {
        "LabelDock.apk", "LabelDock-0.3.3.apk", "PB40-Print-Service-0.3.2.apk", "PB40-Print-Service-0.3.3.apk.zip"
    }) {
      JSONObject json = release("v0.3.3", name);
      assertThrows(IOException.class, () -> UpdateRelease.parse(json, "0.3.2"));
    }
    for (String path : new String[] {
        "PB40-Print-Service/releases/download/v0.3.3/",
        "LabelDock/releases/download/v0.3.3/",
        "PB40-Print-Service-Downloads/releases/download/v0.3.2/"
    }) {
      String name = "PB40-Print-Service-0.3.3.apk";
      JSONObject json = release("v0.3.3", name);
      json.getJSONArray("assets").getJSONObject(0).put("browser_download_url",
          "https://github.com/PlasticBuild/" + path + name);
      assertThrows(IOException.class, () -> UpdateRelease.parse(json, "0.3.2"));
    }
  }

  @Test public void versionedApkWorksBesideChecksums() throws Exception {
    JSONObject json = release("v0.3.3", "PB40-Print-Service-0.3.3.apk");
    JSONObject apk = json.getJSONArray("assets").getJSONObject(0);
    json.put("assets", new JSONArray().put(new JSONObject().put("name", "SHA256SUMS.txt")).put(apk));
    assertEquals("0.3.3", UpdateRelease.parse(json, "0.3.2").version);
    assertNull(UpdateRelease.parse(json, "0.3.3"));
  }

  @Test public void rejectsWrongAssetSourceStateSizeAndDigest() throws Exception {
    for (String key : new String[] {"name", "digest", "size", "browser_download_url", "state"}) {
      JSONObject json = release("v0.3.3", "PB40-Print-Service.apk");
      JSONObject asset = json.getJSONArray("assets").getJSONObject(0);
      asset.put(key, key.equals("size") ? 100000000 : "unexpected");
      assertThrows(IOException.class, () -> UpdateRelease.parse(json, "0.3.2"));
    }
    JSONObject json = release("v0.3.3", "PB40-Print-Service.apk");
    UpdateRelease release = UpdateRelease.parse(json, "0.3.2");
    byte[] hash = new byte[32];
    release.verifyDownload(400000, hash);
    assertThrows(IOException.class, () -> release.verifyDownload(399999, hash));
    hash[0] = 5;
    assertThrows(IOException.class, () -> release.verifyDownload(400000, hash));
    json.getJSONArray("assets").getJSONObject(0).remove("digest");
    assertThrows(IOException.class, () -> UpdateRelease.parse(json, "0.3.2"));
  }

  @Test public void redirectsAreLimitedToGitHubAssetHosts() throws Exception {
    assertTrue(UpdateRelease.trustedRedirect(new URL("https://release-assets.githubusercontent.com/file")));
    assertTrue(UpdateRelease.trustedRedirect(new URL("https://objects.githubusercontent.com/file")));
    for (String url : new String[] {
        "http://objects.githubusercontent.com/file",
        "https://objects.githubusercontent.com.invalid/file",
        "https://objects.githubusercontent.com:4443/file",
        "https://objects.githubusercontent.com@invalid.example/file"}) {
      assertFalse(UpdateRelease.trustedRedirect(new URL(url)));
    }
  }

  private static PackageInfo apk(String version, int code, String signer) {
    PackageInfo info = new PackageInfo();
    info.packageName = "com.plasticbuild.pb40print";
    info.versionName = version;
    info.setLongVersionCode(code);
    info.signingInfo = Shadow.newInstanceOf(SigningInfo.class);
    ShadowSigningInfo signing = Shadow.extract(info.signingInfo);
    signing.setSignatures(new Signature[] {new Signature(signer)});
    return info;
  }

  @Test public void requiresSamePackageAndSignerAndHigherBuild() {
    PackageInfo old = apk("0.3.2", 6, "1234");
    PackageInfo next = apk("0.3.3", 7, "1234");
    Updates.verifyCandidate(old, next, "0.3.3");
    assertThrows(SecurityException.class, () -> Updates.verifyCandidate(old, next, "0.3.4"));
    assertThrows(SecurityException.class, () -> Updates.verifyCandidate(old, apk("0.3.3",6,"1234"), "0.3.3"));
    assertThrows(SecurityException.class, () -> Updates.verifyCandidate(old, apk("0.3.3",7,"4321"), "0.3.3"));
    next.packageName = "dev.plasticbuild.labeldock";
    assertThrows(SecurityException.class, () -> Updates.verifyCandidate(old, next, "0.3.3"));
  }

  @Test public void preferenceSurvivesReopeningAndProviderIsScopedToPB40() {
    assertEquals("com.plasticbuild.pb40print.updates", UpdateProvider.URI.getAuthority());
    try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
      Activity owner = controller.get();
      Updates initial = new Updates(owner);
      assertTrue(initial.automatic());
      initial.setAutomatic(false);
      initial.close();
      Updates reopened = new Updates(owner);
      assertFalse(reopened.automatic());
      reopened.onResume();
      assertFalse(owner.getSharedPreferences("updates", 0).contains("checked"));
      reopened.onPause();
      reopened.close();
    }
  }
}
