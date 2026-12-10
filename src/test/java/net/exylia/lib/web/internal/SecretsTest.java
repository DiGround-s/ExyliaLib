package net.exylia.lib.web.internal;

import com.google.gson.JsonObject;
import net.exylia.lib.config.internal.RecordJson;
import net.exylia.lib.database.DatabaseSettings;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A credential never reaches the web editor and is never taken back from it. */
class SecretsTest {

    private static DatabaseSettings withPassword(String password) {
        DatabaseSettings.Database d = new DatabaseSettings().database();
        DatabaseSettings.Server mysql = new DatabaseSettings.Server(d.mysql().host(), d.mysql().port(),
                d.mysql().database(), d.mysql().username(), password);
        return new DatabaseSettings(new DatabaseSettings.Database(d.type(), d.settings(), d.h2(), mysql,
                d.mariadb(), d.postgresql(), d.mongodb(), d.redis(), d.crossServer()));
    }

    @Test
    void secretsAreLeftOutOfValuesAndSchema() {
        JsonObject json = ValueCodec.toJson(DatabaseSettings.class, "Test", withPassword("hunter2"));
        JsonObject mysql = json.getAsJsonObject("database").getAsJsonObject("mysql");
        assertTrue(mysql.has("username"));
        assertFalse(mysql.has("password"));
        assertFalse(json.getAsJsonObject("database").getAsJsonObject("redis").has("password"));
        assertFalse(json.toString().contains("hunter2"));
        assertFalse(RecordJson.schema(DatabaseSettings.class, "Test").toString().contains("\"password\""));
    }

    @Test
    void aSecretSentBackIsDroppedAndTheFileKeepsItsOwn() {
        DatabaseSettings current = withPassword("hunter2");
        JsonObject json = ValueCodec.toJson(DatabaseSettings.class, "Test", current);
        json.getAsJsonObject("database").getAsJsonObject("mysql").addProperty("password", "stolen");
        ValueCodec.Decoded<DatabaseSettings> back = ValueCodec.fromJson(DatabaseSettings.class, "Test", current, json, "database");
        assertFalse(back.rejected(), () -> back.issues().toString());
        assertEquals("hunter2", back.value().database().mysql().password());
        // The caller's JSON is not changed by the read.
        assertTrue(json.getAsJsonObject("database").getAsJsonObject("mysql").has("password"));
    }

    @Test
    void plainYamlWithACredentialKeyIsNotOffered() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("discord:\n  bot-token: abc\n");
        assertTrue(Discovery.holdsCredentials(yaml));
        yaml.loadFromString("discord:\n  token: abc\n");
        assertTrue(Discovery.holdsCredentials(yaml));
        yaml = new YamlConfiguration();
        yaml.loadFromString("items:\n  a:\n    name: x\n");
        assertFalse(Discovery.holdsCredentials(yaml));
    }
}
